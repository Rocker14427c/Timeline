# 24H Activity Tracker v1.4

## What's new

**Modern, clutter-free UI.** The app now opens on a start screen that explains what the
tracker is for (one 24-hour budget for your whole day) and how to use it (tap a task icon to
start it, when a task hits its limit the next task takes over, customise everything, your
streak builds after 3+ completed days). During onboarding the app asks once for battery
optimisation exemption — after that there is no battery button anywhere in the app, and no
refresh button either: the widget auto-refreshes in realtime (minute-aligned settle plus
live countdown between updates).

**Task splitting.** Any task can be divided into equal parts (e.g. Eat 30m → 3 × 10m) from
the customise screen. When the current part fills, the task pauses and “Other” takes over
automatically; tap the task again to run the next part. Parts render as segments inside every
widget row — `████|----|----` — so you can see exactly how a task is subdivided at a glance.

**Daily history & streak.** The last 14 days are saved. A day counts as “completed” when
every planned task reaches its limit. A streak of 3+ consecutive completed days is shown on
the home screen and in the widget header (🔥 3-day streak), just like the best habit apps —
no “User Left” required to keep it alive.

**Recovery from User Left.** When the day is locked because “Other” ran out, you can borrow
time from another task and add it to the task that caused the lockout. The longer the day has
been locked, the more “Other” must hold before the lock lifts — this keeps the 24-hour total
exact because time that passed while locked cannot be reclaimed.

**Live countdown in the widget header.** The remaining time of the running activity counts
down in realtime against the wall clock, so you see the seconds tick down between the
automatic minute updates — no more static “task • time” display.

**Everything keeps the 24-hour rule absolute.** Time is never created — it is always moved
between tasks. Every edit takes effect immediately, even mid-task.

## What's carried forward from v1.3

- Full customisation: task names, icons (15 glyphs), colours (5 accents), per-task budgets,
  add/delete tasks (max 12), day start (default 00:00), one-tap restore to shipped defaults.
- Consumed time keyed by task id — editing the task list never misaligns tracked progress.
- Automatic fallback to the catch-all (Other), User Left lockout, midnight reset, reboot
  recovery, permission-free minute refresh drivers, dual-mirrored state persistence.

## Install

1. Download `24h-activity-tracker.apk` below and sideload it (allow install from unknown
   sources).
2. **Remove the old widget from your home screen first**, open the app once, then re-add the
   widget: long-press home screen → Widgets → 24H Tracker.
3. During onboarding, allow battery optimisation exemption (recommended on MIUI/OneUI/
   OxygenOS together with the autostart permission).

Fully offline — no accounts, cloud services, ads or analytics — the app does not even request
the INTERNET permission.

---

# 24H Activity Tracker v1.3

## What's new

**The tracker is now fully customisable.** A new in-app screen (*Customise tasks*, reachable
from the *✎ Customise tasks, budgets & day start* button on the main screen) lets you edit
everything:

- **Task name** — rename every task (up to 24 characters).
- **Icon** — pick from 15 built-in glyphs (the five originals plus briefcase, book, coffee,
  music note, dumbbell, droplet, heart, star, leaf and phone).
- **Colour** — the five shipped accent colours per task.
- **Time budget per task** — set with hour/minute pickers or −/+15-minute steppers.
- **Add tasks** (up to 12) and **delete tasks** — budgets are funded from / donated to the
  catch-all task so the day always totals exactly 24 hours.
- **Day start (default 00:00)** — the boundary that begins every tracking day can be moved to
  any local time; reset, rollover and the midnight alarm all follow it.

**The 24-hour rule is absolute.** Increasing a task never creates time — the extra is always
borrowed from another task's *remaining* whole time (you pick the donor). Decreasing a task
returns its time to that same donor. Time already spent today can never be clawed back.
Editing, adding or deleting tasks — or moving the day boundary — takes effect **immediately,
even mid-task**: the running timer keeps its progress (consumed time is keyed by task id, not
position), the widget re-renders at once, and the day boundary re-anchors cleanly.

**One tap restores everything you shipped with.** *↺ Shipped defaults* wipes every
customisation — the 5 shipped tasks with their exact budgets (Walk 30m · Study 15h · Eat 30m ·
Sleep 6h · Other 2h), the 00:00 day start, all icons, colours and names — and puts back
exactly what the app shipped. Today's tracked progress is kept.

## What's fixed

**The widget header no longer shows the previous task after a switch.** The old task name (and
its live countdown) persisted in the header/banner row after tapping a different activity,
while the rows updated correctly. The header and banner are now re-rendered from the current
plan and state on every repaint and every tap — no stale name, no orphaned countdown — with
zero change to anything else.

## Upgrading from v1.2

Everything about v1.2 is preserved: the five shipped tasks, auto-start at 00:00, Sleep
auto-triggering first, user choice after that, auto-fallback to Other, the User Left lockout,
boot downtime charged to Other — all exactly as before. Your tracked progress carries over
untouched (consumed time is migrated to the new id-keyed storage automatically). The widget
picker preview remains the stock 4×4. Remove the old widget and re-add it after the update if
your launcher caches it.

---

## v1.2 (previous release)

## What's fixed

**Realtime widget refresh — including in deep idle.** The header now hosts a live,
second-by-second countdown of the running activity, rendered by the launcher itself (a
Chronometer), so the display never sits dead between updates — not even overnight in deep
idle. A live countdown to 00:00 shows while the widget is waiting to start. Independently of
the live ticker, the whole widget re-settles and repaints on the system clock: a
minute-aligned one-shot driver plus a self-perpetuating catch-all, the launcher's own
half-hourly cycle, and the `DATE_CHANGED` midnight net — every mechanism alone recovers the
full state on its next fire, and accounting stays timestamp-exact throughout.

**Tap the widget to refresh it.** The header (and the new ↻ glyph on it, and the state
banner) now re-settles the engine against the system clock and repaints immediately on tap.

**Task switching from the widget works again.** Row taps use a fill-in intent merged into the
list's pending-intent template — Android 12+ silently drops fill-in extras of an *immutable*
template, which is why tapping the icons did nothing. The template is now created as
`FLAG_MUTABLE` (the documented mechanism for widget collection taps), and all five activity
icons switch reliably again.

**Manual time changes no longer corrupt the day.** Moving the clock in Settings (or a big NTP
correction) was being misread as a phone reboot, dumping the entire "gap" into Other — start at
00:00 with Sleep, jump to 05:50, and you'd see Other maxed out with ~5h 58m of Sleep left.
Time accounting is now purely wall-clock, like deep-idle recovery always was: Sleep consumes
exactly 5h 50m and shows exactly 10 minutes left. Only a genuine monotonic-clock reset (a real
reboot) charges downtime to Other. This also holds across timezone changes and date flips.

**The alarm feature is removed.** The app no longer requests or uses the exact-alarm
permissions (`SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM`) and the in-app *Exact alarms* button is
gone. Every refresh driver is permission-free. Tracking follows the system clock; no alarm of
any kind is needed or requested.

**Instant 00:00 reset.** A dedicated one-shot alarm fires just past local midnight (with
`DATE_CHANGED` as a second net), so the day rollover — zeroed bars, all buttons enabled, Sleep
from zero, even after User Left — is applied and repainted at 00:00 even if the phone idles
straight through midnight. Rollover math is timestamp-exact and splits any unsettled gap at
00:00, so the 24-hour budget is never affected by when settlement happens to run.

## Install

1. Download `24h-activity-tracker.apk` below and sideload it (allow install from unknown
   sources).
2. **Remove the old widget from your home screen first**, open the app once, then re-add the
   widget: long-press home screen → Widgets → 24H Tracker.
3. Tap **Battery ✓** inside the app (recommended on MIUI/OneUI/OxygenOS together with the
   autostart permission).

Fully offline — no accounts, cloud services, ads or analytics — the app does not even request
the INTERNET permission.
