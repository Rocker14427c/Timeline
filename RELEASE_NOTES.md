# 24H Activity Tracker v1.2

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
