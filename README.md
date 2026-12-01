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

These allocations total **1,440 minutes**. A fresh install starts tracking immediately: the
current local day is opened at its boundary and the elapsed part is charged to Other through the
reboot-downtime rule. Each day starts with Sleep (configurable). Users can switch to another
unfinished task without losing elapsed progress. Completing a non-Other task falls through to
Other; exhausting Other with unfinished work enters User Left. Day boundaries, the first task,
the fallback task and the history-retention window are configurable in Settings, and a
**Strict/Flexible** day mode is available (Flexible treats budgets as optional targets).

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

The app keeps your recent local days on-device (configurable, default 90 days; `0` keeps
forever, hard-capped at 3,660 days). Daily records retain task identity, planned and actual
time, interrupted status, recovery totals, and schedule adjustments—even when a task is later
renamed or deleted. A qualifying day is one where the full schedule is accounted for and
completed. A streak is shown only after at least three consecutive qualifying days; an
unresolved User Left breaks it immediately.

Recovery shows a non-mutating preview of the task's added minutes and the exact donor debits.
Other is used first, followed by the future donors you select. The operation is applied only if
the full amount can be accounted for without taking elapsed time or time reserved for split
breaks. An unsuccessful preview leaves User Left and all allocations unchanged.

## Widget and timing

The widget rows are bound from the same persisted schedule and active-task state as the app.
The header countdown is an Android `Chronometer` using an absolute timestamp; the launcher can
render its seconds without a per-second app service. Refreshes are **boundary-aligned**: a
one-shot inexact alarm fires at the next task transition boundary, plus an inexact 30-minute
safety refresh. Widget lifecycle callbacks and boot/time-zone broadcasts re-settle
timestamp-based state and refresh the rows (clock adjustments are runtime-registered by the
activity, since manifest receivers cannot see them on API 26+). There is no per-second service,
no exact-alarm permission, and no `updatePeriodMillis` polling. Reboot downtime is charged to
Other; task progress survives process death, reboot and widget recreation.

Android and individual launchers may defer background work in Doze or under OEM battery
management. The system countdown can reach zero before the next deferred app update refreshes
the task rows. The app does not request exact-alarm permissions, run a foreground countdown
service, or promise unrestricted launcher refreshes. First-launch onboarding briefly explains
the app and offers the standard Android battery-optimization settings flow once; it is optional
and can be skipped.

## Storage and backup

State lives in mirrored SharedPreferences under a versioned schema (`schema:3`). Every save is
**atomic** (encode → temp file → fsync → swap into both mirrors), a monotonic `savedAt`
fingerprint picks the freshest readable copy, and the two newest decodable payloads are kept as
rolling backups. Undecodable payloads are **quarantined**, never overwritten, and the read
path heals from backups automatically. Legacy v1.2/v1.3 preferences are migrated read-only by
the migration chain (`core/Migrations.java`) with fixture-driven tests. Android cloud/device
backups are disabled (`allowBackup="false"` + `data_extraction_rules`): **the in-app export /
import in Settings is the supported backup path.**

## Install, build and verify

- Download the APK from GitHub Releases, or build locally with `bash build.sh` (Android SDK
  build-tools + a platform, a JDK, and `zip`).
- Run `bash run-tests.sh` for the pure-JVM engine suite (1.1M randomized stability checks plus
  focused suites for the engine, widget header, migrations, segments, DST, store and palette).
  With no system JDK it auto-provisions a sha1-verified ECJ against a `jdk4py` JRE.
- `bash ci/apk-static-checks.sh` verifies a built APK with Android SDK tools (package, SDK
  levels, permissions, component wiring, widget metadata, dex contents, signature).
- `bash ci/emulator-script.sh` is the emulator smoke test; it runs only when the CI runner has
  KVM (`/dev/kvm`). Current verification: engine suite green, APK builds and signs in CI,
  static APK checks green — no emulator run yet.
- CI is `.github/workflows/build.yml`: JVM tests → signed APK build (the APK is committed back
  to the branch) → static APK checks (hard gate) → emulator verification when KVM is available.
  Pushing a `v*` tag additionally publishes a GitHub Release with the APK.

## Source layout

- `app/src/main/java/com/timeline24/tracker/core/RoutineEngine.java` — Android-free schedule,
  timestamp settlement, splits, recovery, presets, streaks and history retention.
- `app/src/main/java/com/timeline24/tracker/core/Migrations.java` — ordered schema migrations.
- `app/src/main/java/com/timeline24/tracker/core/{MiniJson,PayloadCodec,StateStore,StateRepository}.java`
  — small JSON codec, payload encode/decode, atomic store with backups/quarantine, Android shell.
- `app/src/main/java/com/timeline24/tracker/core/Segments.java`, `WidgetHeaderModel.java` —
  the per-day segment accounting log and the widget header/banner decision model.
- `app/src/main/java/com/timeline24/tracker/ui/Palette.java` — hand-rolled M3 tonal schemes
  (dark/light/AMOLED) with a WCAG contrast contract test (`tools/tests/PaletteTest.java`).
- `Tracker.java`, `WidgetRenderer.java`, `WidgetService.java`, receivers — persistence,
  boundary-aligned timestamp scheduling and synchronized RemoteViews.
- `MainActivity.java` — Today, Customize, History and Settings screens, onboarding and recovery.
- `tools/tests/*Test.java` — JVM suites; `tools/fixtures/` holds real legacy payloads.

## Known limits

- No emulator/device run yet (CI runners lack KVM); on-device behaviour is CI-verified only at
  the static-APK level plus the JVM engine suite.
- The shipping UI keeps the v1.2 layout with programmatic views; dynamic wallpaper-based
  colours, an adaptive two-pane layout, haptics, Undo snackbar, insights/timeline screens,
  notifications, Quick Settings tile, launcher shortcuts and per-app language are not built yet
  (see `docs/IMPROVEMENT_PLAN.md`, phases 2–6, for the full plan and the explicit cut rule).
- The widget refreshes at boundaries plus a 30-minute inexact safety net; on aggressive OEM
  battery managers the launcher may lag behind the system `Chronometer` (the app requests no
  exact-alarm permission and runs no foreground service).
- Recovery/engine messages are English-only inline text; user-visible UI strings are resources,
  but engine-generated messages and a few inline formatting fragments are not yet externalized.
- `validSchedule` rejects an unknown `dayMode` at decode/import time; out-of-range
  day-start/retention values are tolerated and clamped at use.

## Privacy

Tracking data stays in mirrored SharedPreferences on the device. No account, cloud service,
analytics or `INTERNET` permission is used. OS-level backups are disabled; export/import in
Settings is the supported backup path.
