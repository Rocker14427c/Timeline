# 24H Activity Tracker v1.1

## What's new

**Scrollable widget** — the five activity rows now live in a scrollable list: all five fit a
standard 4×4 placement, and on smaller placements the widget scrolls up-down so no activity is
ever hidden.

**Bulletproof minute & midnight refresh** — fixes the reported bug where the User Left (or
all-completed) state did not auto-restart at 00:00. Updates are now driven by three
*independent* mechanisms, each of which alone recovers the full state on its next fire:

1. The exact minute alarm chain, now **re-armed before any rendering** so a rendering failure
   can never kill the chain (the likely cause of the stale widget).
2. A self-perpetuating catch-all alarm that never needs re-arming and re-establishes the exact
   chain whenever it fires.
3. System-driven updates: the launcher's own half-hourly widget cycle plus `DATE_CHANGED` /
   `TIME_SET` / `TIMEZONE_CHANGED` / `BOOT_COMPLETED` broadcasts — the date-flip broadcast
   triggers the 00:00 reset at midnight even if every alarm was lost (e.g. killed by
   aggressive OEM battery managers).

Also in this release:

- Mirrored state files: a corrupted state file now falls back to a mirror instead of silently
  resetting your day.
- A **Battery ✓** button in the app that requests battery-optimization exemption — recommended
  on MIUI / OneUI / OxygenOS phones together with the *autostart* permission.
- Compact rows so all five activities fit a 4×4 placement.

## Install

1. Download `24h-activity-tracker.apk` below and sideload it (allow install from unknown
   sources).
2. **Remove the old widget from your home screen first**, open the app once, then re-add the
   widget: long-press home screen → Widgets → 24H Tracker.
3. Tap **Battery ✓** and **Exact alarms** inside the app.

Fully offline — no accounts, cloud services, ads or analytics — the app does not even request
the INTERNET permission.
