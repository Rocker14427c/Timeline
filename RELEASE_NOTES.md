# 24H Activity Tracker v1.3

## Reliability and safety (this build)

The v1.3 line is now backed by an explicit verification story and a much safer storage layer:

- **Atomic persistence with backups and quarantine.** Every save encodes → writes a temp file →
  fsyncs → swaps into two mirrored stores with a monotonic `savedAt`; the two newest decodable
  payloads are kept as rolling backups. Corrupt payloads are quarantined, never overwritten,
  and the read path heals from backups automatically.
- **Schema migrations with fixtures.** Legacy v1.2/v1.3 preferences migrate read-only through an
  ordered migration chain (`schema` 1→2→3), tested against real legacy fixtures in
  `tools/fixtures/`.
- **Widget correctness.** The header countdown/banner logic is a tested, Android-free model
  (`WidgetHeaderModel`): tracking shows a timestamp-based countdown, waiting shows the start
  time, User Left shows a red reset banner, completion shows a completion state.
- **Boundary-aligned refresh.** Widget alarms fire at task boundaries plus an inexact 30-minute
  safety refresh; per-minute ticking is gone, `updatePeriodMillis` is 0, and dead manifest
  broadcasts (`TIME_SET`/`DATE_CHANGED`/`ACTION_TIME_SET`) were removed. Clock changes are
  runtime-registered by the activity (API 33+ uses `RECEIVER_NOT_EXPORTED`).
- **Backups off.** `allowBackup="false"` with `dataExtractionRules` exclude everything; the
  in-app export/import in Settings is the supported backup path.
- **Engine fixes.** Streak bucketing respects the configured day start; `validSchedule`
  rejects an unknown `dayMode` at decode/import; out-of-range day-start/retention values are
  tolerated and clamped.
- **Release hygiene.** All user-visible UI strings live in `res/values/strings.xml`
  (aapt-safe names), predictive back is enabled (API 33+), the UI is edge-to-edge on API 30+,
  and the APK builds and signs reproducibly in CI.

**Verification:** 1.1M+ randomized JVM engine checks plus focused suites (engine, widget
header, migrations, segments, DST, store, palette) are green; the signed APK builds in CI and
passes the static aapt2/apksigner checks. No emulator run yet (CI runner lacks KVM).

## A real upgrade to the v1.2 tracker

The five shipped tasks, names, icons, colors, order, durations, Sleep-first midnight start,
automatic progression and tap-to-switch behavior remain the default. The routine can now be
customized without replacing the tracker with a mockup or clearing its stored state.

### What's new

- **Editable schedules and presets:** rename, recolor with the original icon families, reorder,
  add, duplicate and delete tasks. Allocation edits borrow or return only future unelapsed
  minutes and preview the counterparty. The daily budget remains 1,440 minutes. A confirmed,
  immutable **Restore v1.2 defaults** action restores the original routine without deleting
  local history or custom presets.
- **Split sessions:** divide a task into active parts that sum exactly to its allocation.
  Optional automatic breaks consume Other's existing allocation; they never add time to the
  day. The tracker will not resume a split task after Other is exhausted.
- **Recovery and history:** retain task identity, planned/actual/interrupted time, recovery and
  schedule adjustments for the latest 14 local dates. Recovery previews exact donor changes,
  uses Other first and applies only when the full amount is funded by unelapsed allocations.
  Unresolved User Left cannot be cleared by an unfunded operation. Streaks require three
  consecutive qualifying days.
- **Synchronized widget:** app and widget rows use the same persisted state and dynamic task
  IDs. The header countdown is timestamp-based and launcher-rendered; state is recomputed on
  taps, widget lifecycle, boot, clock and time-zone events, with a one-shot inexact refresh
  alarm. There is no per-second background service or exact-alarm permission.
- **Redesigned app and onboarding:** Today, Customize, History and Settings screens; short
  first-launch guidance; and a one-time optional Android battery-optimization settings flow.
  Skipping the request is supported, and there is no repeated prompt or redundant main-screen
  battery button.
- **Data migration:** existing v1.2 tracker preferences are migrated into the versioned,
  mirrored local store. Restore-defaults does not wipe the 14-day history or custom presets.

## Platform limitation

Android Doze, launcher policy and OEM battery managers can defer background widget row
repaints. The launcher-rendered countdown can continue from its deadline, but a deferred update
may leave the other row details stale until the next system delivery, app open or widget
refresh. The app avoids an always-running service and does not claim unrestricted updates.

## Build and checks

`bash run-tests.sh` runs the pure-JVM regression suites (auto-provisions an ECJ toolchain when
no system JDK is available). `bash build.sh` builds the signed APK with the Android SDK/JDK.
CI runs the JVM tests and APK build, enforces the static APK checks, and performs emulator
verification only when KVM is available. Tagging `v*` publishes a GitHub Release with the APK.
