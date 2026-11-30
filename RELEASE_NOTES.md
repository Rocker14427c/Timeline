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

`bash run-tests.sh` runs the pure-JVM regression suites. `bash build.sh` builds the signed APK
with the Android SDK/JDK. CI also has static APK checks and a booted-emulator smoke script.
