# 24H Activity Tracker

A lightweight, offline Android tracker with a customizable home-screen widget. The v1.3
upgrade keeps the shipped v1.2 routine as the default while adding schedule editing, split
tasks, recovery and local history.

## Original v1.2 defaults

| Task | Icon / colour | Allocation |
|---|---|---:|
| Walk | Footprints · amber `#F5B942` | 30 min |
| Study | Book · coral `#F06470` | 15 h |
| Eat | Fork and knife · emerald `#36B779` | 30 min |
| Sleep | Moon · lavender `#A78BFA` | 6 h |
| Other | Dots · slate `#94A3B8` | 2 h |

These allocations total **1,440 minutes**. New installs wait until local midnight (apart from a
small two-minute first-launch window just after midnight); each day starts with Sleep. Users
can switch to another unfinished task without losing elapsed progress. Completing a non-Other
task falls through to Other; exhausting Other with unfinished work enters User Left.

## Customize safely

- Rename tasks, change their icon and allocation, add or delete tasks, reorder them, and save or
  load custom presets. **Restore v1.2 defaults** is a separate, confirmed built-in action; it
  cannot be overwritten and does not remove history or saved presets.
- The daily budget is kept at 1,440 minutes. A duration increase previews its counterparty and
  borrows only unelapsed time (Other is the default donor). A decrease returns time to the
  selected task. Changes that would consume elapsed time, make an allocation negative, or
  violate a split budget are rejected without applying the schedule edit.
- Split a task into up to twelve active parts whose durations must sum to that task's
  allocation. Optional automatic transitions take configured breaks from Other's existing
  allocation; they never extend the day. If Other is exhausted, the normal User Left rule
  applies.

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

## Widget and timing

The widget rows are bound from the same persisted schedule and active-task state as the app.
The header countdown is an Android `Chronometer` using an absolute timestamp; the launcher can
render its seconds without a per-second app service. The app's alarms wake it only at **real
boundaries** — the next task transition and the next day start — plus one **lowest-frequency
safety refresh (15 minutes)**; the live countdown needs no wake-ups at all. This is a battery
trade-off: rows can be up to ~15 minutes stale inside a long task interval, while settlement
itself is timestamp-based and always exact. Widget lifecycle callbacks and boot/time/time-zone
broadcasts re-settle state and refresh the rows; all persistence runs off the main thread
(`goAsync()` in receivers) and writes only when the state changed. Reboot downtime is charged
to the fallback activity; task progress survives process death, reboot and widget recreation.

Android and individual launchers may defer background work in Doze or under OEM battery
management. The system countdown can reach zero before the next deferred app update refreshes
the task rows. The app does not request exact-alarm permissions, run a foreground countdown
service, or promise unrestricted launcher refreshes. First-launch onboarding briefly explains
the app and offers the standard Android battery-optimization settings flow once; it is optional
and can be skipped.

## Modes and the timeline record

- **Strict budget mode** (the original behaviour): task budgets cap their daily time; when a
  budget runs out the app switches on. The fallback activity absorbs the rest of the local day
  (23h/25h daylight-saving days included).
- **Flexible log mode**: time always stays on the activity you are doing — exceeding a target
  never forces a switch — and the timeline is an editable record of your real day.
- In both modes the widget's tappable timeline rows show exactly where time went, including
  gaps left by lost device time; editing them in the app updates the record with overlap and
  exact-fill validation.

## Your data

- State lives in one local JSON file written atomically on every state change (never on the
  main thread), with a rolling backup and a quarantine area for damaged files: a record that
  cannot be read is kept aside and the app tells you — it is never silently overwritten.
- Legacy SharedPreferences state (v1.2 and the v1.3 mirror format) is migrated once on upgrade
  and left untouched as a read-only migration source.
- The three "timeline data" export actions in Settings copy the current state and recent
  backups into your own Documents folder.

## Install, build and verify

- Download an APK from GitHub Releases, or build locally with `bash build.sh` (Android SDK
  build-tools/platform, JDK 8+, and `zip` required).
- Add the widget from the launcher after installing. Existing v1.2 tracker preferences are
  migrated into the versioned local store; app data is not intentionally cleared.
- Run `bash run-tests.sh` for the pure-JVM engine regressions. `bash ci/apk-static-checks.sh`
  checks a built APK with Android SDK tools. `bash ci/emulator-script.sh` is the Android
  emulator smoke test used by CI; it expects `dist/24h-activity-tracker.apk` and a booted,
  writable emulator.
- CI is configured in `.github/workflows/build.yml` to run the JVM tests and APK build, then
  perform static and (when KVM is available) emulator verification.

## Source layout

- `app/src/main/java/com/timeline24/tracker/core/RoutineEngine.java` — Android-free schedule,
  timestamp settlement, splits, recovery, presets and 14-day history.
- `app/src/main/java/com/timeline24/tracker/RoutineCodec.java` — versioned JSON codec for the
  mirrored local state.
- `Tracker.java`, `WidgetRenderer.java`, `WidgetService.java`, receivers — persistence,
  timestamp scheduling and synchronized RemoteViews.
- `MainActivity.java` — Today, Customize, History and Settings screens, onboarding and recovery.
- `tools/tests/RoutineEngineTest.java` — dynamic schedule and regression coverage.

## Privacy

Tracking data stays in mirrored SharedPreferences on the device. No account, cloud service,
analytics or `INTERNET` permission is used.
