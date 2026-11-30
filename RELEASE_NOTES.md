# 24H Activity Tracker v1.3.5

## The same tracker, rebuilt around the day you actually have

versionCode 5 · minSdk 26 · targetSdk 34 · no `INTERNET` permission

The five shipped tasks, names, glyphs, colours, order, durations, Sleep-first start, automatic
progression and tap-to-switch behavior remain the default. Everything around them is new: a
four-destination UI, an expanded editor, on-device backup, optional notifications, and full
English/Hindi parity. Existing state is migrated, never cleared.

### What's new

- **Four destinations over bottom navigation.** Today (hero ring, live countdown, streak, quick
  actions, drag-to-reorder task list), Customize (editor, splits, duplicate, delete, templates,
  presets), History (week summary, planned-vs-actual bars, insights, day donut, achievements,
  day list with per-day recovery) and Settings. Each destination binds to one settled snapshot;
  the per-second path only repaints text, colour and progress, and rows are rebuilt only when the
  schedule signature changes. Every displayed number is derived from timestamps — nothing is
  counted from ticks.
- **Expanded customization.** Up to 16 tasks, 30 glyphs, 17 colours (index 0 keeps the locked
  family colour), 500-character notes, five templates (Student, Shift, Balanced, Focus,
  Wellness — each exactly 1,440 minutes and applied atomically), up to 12 named presets, splits
  of up to 12 parts with break intervals, duplicate with allocation transfer, and delete that
  hands the freed minutes to a recipient you choose.
- **Custom day boundary.** Any start hour for shift work, re-anchored through the engine;
  retained history keeps the boundary each record was written with.
- **Backup and restore.** JSON export in a versioned envelope (`24h-tracker-backup`,
  `envelope: 1`) and CSV export through the Storage Access Framework, 8 MB cap, filenames
  `24h-tracker-yyyyMMdd-HHmm.ext`. Import previews the file's version, export time, day count and
  time zone and asks before replacing anything; the payload is re-settled under the device clock
  inside one transaction. The scanner accepts bare payloads and pretty-printed documents and
  tracks brace depth and string escapes, so embedded metadata cannot impersonate a payload.
- **Notifications, off by default.** Transition and state alerts on one channel, a day recap on a
  low-importance channel, quiet hours, and a 10-minute snooze that re-arms one inexact wake-up.
  The permission is requested once, is never required, and suppressing an alert never loses the
  de-duplication key. A Quick Settings tile shows and switches the active task.
- **Themes and type.** System/Dark/Light/AMOLED resolved from theme attributes, an accent picker
  over the shipped swatches, tonal surfaces instead of shadows, bounded ripples on every
  touchable, and reduced-motion support that collapses animations when the system turns them off.
- **Widget.** Text sized in `sp`, one spoken summary per row with decorative glyphs hidden from
  accessibility, auto/dark/light widget themes, a compact mode, and resizing from 4×4 down to
  2×2. Widget strings are localized — the header, banner and row states no longer ship hardcoded
  English.
- **First run.** A four-page tour covering the day boundary, the 1,440-minute budget,
  customization and recovery, then the two optional system permissions. Back or Skip dismisses it
  for good; neither permission is requested again.
- **Version single-sourced.** `build.sh` generates `BuildConfig` from the manifest, so About, the
  backup envelope and the APK can no longer disagree, and it compiles against the newest *stable*
  platform it finds rather than a preview SDK.

### Guarantees carried over

- The daily budget stays 1,440 minutes. Allocation edits borrow or return only future unelapsed
  minutes, preview the counterparty, and are rejected without applying when they would consume
  elapsed time, go negative, or violate a split budget.
- **Restore v1.2 defaults** remains a separate, confirmed built-in action that never removes the
  14-day history or saved presets.
- Recovery is atomic and previewed: Other first, then the donors you select, applied only when the
  full amount is funded. An unfunded request changes nothing, and an unresolved User Left cannot
  be cleared by one. Streaks still require three consecutive qualifying days.
- No foreground service, no exact-alarm permission, no per-second background work: settlement is
  timestamp-derived on taps, widget lifecycle, boot, clock and time-zone events, plus one-shot
  inexact alarms.

### Verification

- `run-tests.sh` — 27 pure-JVM suites, including nine added for this release: expanded task
  identity and notes, duplicate carrying allocation and split shape, custom day boundary,
  template exactness and atomicity, preset management, reports that are derived and never
  invented, the locked palette family colours, and the backup envelope round trip.
- `tools/check-ui-refs.py` — every resource reference resolves and the English/Hindi catalogues
  stay aligned (591 resources).
- `tools/check-api.py` — parses all 44 Java sources to verify member names, call arity,
  format-string argument counts, imports and self-referencing initializers, because no JDK is
  available in the authoring environment.
- `ci/apk-static-checks.sh` and `ci/emulator-script.sh` — signed-APK verification and the booted
  emulator smoke test (midnight start, tap-to-switch, timestamp accrual, auto-fallback to Other,
  User Left, day rollover and reboot recovery).

### Platform limitation

Android Doze, launcher policy and OEM battery managers can defer background widget row repaints.
The launcher-rendered countdown can continue from its deadline, but a deferred update may leave
the other row details stale until the next system delivery, app open or widget refresh. The app
avoids an always-running service and does not claim unrestricted updates.

---

# 24H Activity Tracker v1.3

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
- **Synchronized widget:** app and widget rows use the same persisted active-task state and
  dynamic task IDs. The header countdown is timestamp-based and launcher-rendered; state is
  recomputed on taps, widget lifecycle, boot, clock and time-zone events, with a one-shot inexact
  refresh alarm. There is no per-second background service or exact-alarm permission.
- **Redesigned app and onboarding:** Today, Customize, History and Settings screens; short
  first-launch guidance; and a one-time optional Android battery-optimization settings flow.
  Skipping the request is supported, and there is no repeated prompt or redundant main-screen
  battery button.
- **Data migration:** existing v1.2 tracker preferences are migrated into the versioned,
  mirrored local store. Restore-defaults does not wipe the 14-day history or custom presets.
