# 24H Activity Tracker v1.5

## Reliability, honesty, and a timeline you can edit

v1.5 rebuilds the app's foundations and finishes the product surface: every control works,
your data cannot be silently lost, and the timeline shows exactly where every minute went.

### Reliability and data safety

- **Atomic local storage with backups:** state is written on state change only (never on the
  main thread) to one JSON file with atomic replace, a rolling backup, and a **quarantine**
  area. A record that cannot be read is kept aside and the app tells you — it is never
  silently overwritten. Legacy v1.2/v1.3 data migrates losslessly on upgrade.
- **Honest time records (segment log):** every day is a contiguous timeline of segments;
  totals derive from it exactly. Time lost to reboots appears as *untracked time* — never
  invented — and can be recovered or left visible.
- **DST and clock correctness:** 23/24/25-hour days are exact (America/New_York and
  Europe/London verified by tests); mid-day time-zone changes keep the day's progress.
- **Battery-friendly alarms:** wake-ups only at real boundaries (task transitions, day
  start) plus one 15-minute safety refresh. The countdown is rendered by the launcher.

### Two modes, one record

- **Strict budget** (the original behaviour) and **Flexible log** (time stays on what you
  are doing; targets never force a switch) — pick at first launch or in Settings.
- **Configured day start** (e.g. 22:30), first-activity choice, and history retention
  (30/90/365 days or forever).

### Everything is editable

- **16 icons and 14 colours** per activity, splits with live preview, duplicate, archive
  (history keeps its identity) and restore, presets, and reorder.
- **Timeline editing:** today's segments can be re-attributed, split, or deleted (deletes
  become untracked gaps — no overlaps are possible).
- **History:** streak, Day/Week/Month/Full ranges, expandable days with the segment
  timeline.

### Widgets, tile, shortcuts, export

- Widget at three sizes: 4×4, 4×2, and a compact 2×1 "Now" with a live countdown.
- Quick Settings tile shows the active activity; launcher shortcuts jump in.
- **Export/import:** JSON backup and CSV timeline to a location you choose (verified
  import with automatic backup of the replaced state).
- Opt-in daily summary notification (nothing is ever posted without the switch).

### Fixed across the app

- The widget TRACKING header bug, no-op preview rows, scroll loss on refresh, rotation
  resets, wasteful per-minute alarms, silent data wipes, and every remaining no-op control —
  the interaction audit (`docs/IMPROVEMENT_PLAN.md` §a) now shows every row "working".
- Works in light and dark themes and at font scales 1.0/1.3/2.0; 48 dp touch targets;
  task names wrap without moving counters.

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
