# 24-Hour Activity Tracker — Premium Android Widget

A lightweight, fully offline Android app whose **product is an interactive home-screen widget**
that tracks your daily activities inside a single 24-hour budget — five shipped as sensible
defaults, **every one of them (and the total structure itself) fully customisable in-app**.

## v1.4.2 — fixes

- **Task splitting:** split any task into equal or custom-duration parts (e.g. Eat 30m →
  5m + 10m + 15m). When a part fills, the task pauses and “Other” takes over; tap the task
  again to run its next part. ASCII segments such as `####|>>>>|----` show completed, active
  and pending parts in every row.
- **Daily history & streak:** the last 14 days are saved; a day is “completed” when every
  planned task reaches its limit. A streak of 3+ consecutive completed days is shown
  (🔥 3-day streak) on the home screen and in the widget header.
- **Recovery from User Left:** when the day is locked because “Other” ran out, you can borrow
  time from another task and add it to the task that caused the lockout. The longer the day
  has been locked, the more “Other” must hold before unlocking — keeping the 24-hour total
  exact.
- **Modern, clutter-free UI:** the app opens on a start screen that explains what the tracker
  is for and how to use it, and asks once for battery optimisation. The main screen shows
  today's compact task list and streak chip, with settings and an add-widget action. There
  are no refresh or battery buttons after onboarding.
- **Live countdown in the widget header:** a native Android Chronometer counts down each
  second between redraws. State settlements run every second while a task is active and at
  minute cadence otherwise; the widget has no manual refresh control.



| Activity | Icon        | Colour             | Daily limit |
|----------|-------------|--------------------|-------------|
| Walk     | Footprints  | Amber `#F5B942`    | 30 minutes  |
| Study    | Open book   | Coral red `#F06470`| 15 hours    |
| Eat      | Fork & knife| Emerald `#36B779`  | 30 minutes  |
| Sleep    | Moon        | Lavender `#A78BFA` | 6 hours     |
| Other    | Three dots  | Slate grey `#94A3B8`| 2 hours    |

The five limits total **exactly 24 hours**. These are the *shipped defaults* — nothing about
them is fixed (see [Customisation](#customisation)). Deep charcoal widget body (`#151923`), glass-like
rows, rounded progress bars whose fill always matches the activity colour, a glowing ring plus
`ACTIVE` pill on the running activity, check badges on completed ones, and a locked appearance
during waiting / user-left states. The rows live in a scrollable list: all five fit a standard
4×4 placement, and smaller placements scroll up-down so **no activity is ever hidden**.

## Getting the APK

- **GitHub Releases:** grab the latest APK from the [Releases](../../releases) section.
- **Repo:** every push builds `dist/24h-activity-tracker.apk` on this branch.
- **Local:** `bash build.sh` (needs Android SDK with build-tools + a platform, JDK 8+, `zip`).

Install: `adb install -r 24h-activity-tracker.apk` (or sideload the file), then add the widget:
**long-press home screen → Widgets → 24H Tracker → drag the 4×4 widget out**.
The app opens on a start screen (what it does, how to use it, battery optimisation once),
then the main screen shows today's compact task list and streak, with a bottom-pinned
  *Add Widget to Home Screen* action and a settings gear for customisation. No exact-alarm
permission is requested.

## Customisation

Open the app → **Customise tasks**. Everything about the tracker is editable, and the changes
take effect **immediately — even while a task is running** (the running timer keeps its
progress; consumed time is keyed by task id):

- rename any task, swap its icon (15 glyphs) or its colour;
- per-task time budget via hour/minute pickers or −/+15-minute steppers;
- **split any task into equal or custom-duration parts** (up to 24; custom minute values
  must sum exactly to the task budget) — when a part fills, “Other” takes over; tap again for
  the next part;
- **add tasks** (up to 12) and **delete tasks**;
- move the **day start** (default 00:00) to any local time — reset, rollover and the
  midnight alarm all follow it;
- **recover from User Left** — borrow time from another task to unlock a locked day;
- **↺ Shipped defaults** restores the complete shipped setup in one tap (the five tasks and
  their exact budgets, 00:00 day start, icons, colours, names); today's progress is kept.

**The 24-hour rule is absolute.** Raising a task's budget borrows time from another task's
*remaining* budget (you pick the donor) — time is never created. Lowering a task returns time
to that donor. Time already spent today can never be taken back. Add/delete are funded from /
donated to the catch-all task, so the day always totals exactly 24 h.

## Behaviour contract (as implemented and verified)

- **Single runner.** Exactly one activity accumulates at any moment. Tap a circular icon on the
  widget to switch: the previous timer stops at the tap instant, the new one resumes its old
  progress. Tapping the active activity never resets it; completed activities cannot be
  selected again that day.
- **Split parts.** A task divided into N parts runs one part at a time. When the current part
  fills, the task pauses and the catch-all (Other) automatically resumes. Tap the task again
  to start the next incomplete part. Completed parts are shown as filled segments in every
  row (`####|>>>>|----`).
- **Automatic fallback.** When Walk/Study/Eat/Sleep reaches its limit, Other automatically
  resumes from its own progress. When Other reaches its 2-hour limit the day ends:
  **User Left ❌** — all timers stop, all buttons are disabled, everything stays locked until
  midnight, even if other activities still have unused time. Use *Recover…* to borrow time
  from another task and reopen the day.
- **Daily history & streak.** Each day that ends with every planned task complete counts as a
  completed day. The last 14 days are kept; 3+ consecutive completed days light the streak
  chip on the home screen and in the widget header.
- **Recovery from User Left.** From a locked day, move time from any other task into the task
  that caused the lockout. The longer the day has been locked, the more “Other” must hold
  before the lock lifts — this keeps the 24-hour total exact because time that passed while
  locked cannot be reclaimed.
- **Shipped defaults (out of the box).** The table above is what the app tracks before any
  customisation, with auto-start at 00:00 and Sleep starting the day.
- **First install.** Installed mid-day, the widget waits: *Starts at 00:00*, a live countdown
  (*Starts in 08h 25m*), zeroed bars and disabled icons. At 00:00 all bars reset, all buttons
  enable and **Sleep starts from zero** — on every new day, including after User Left.
- **Reboot recovery.** Boot downtime is untracked time charged to Other (once), the previously
  active activity keeps its progress and automatically resumes after boot. If downtime
  exhausts Other, the day ends in User Left instead. A reboot crossing midnight splits the
  downtime at 00:00 across the two days' Other budgets, and the new day still starts with
  Sleep. Ordinary app closure, swipe-away and screen-off are *not* reboots — tracking simply
  continues (accounting is timestamp-based, not tick-based).
- **Live countdown, no refresh control.** The widget header uses Android's native
  Chronometer for a second-by-second countdown to the active task or part's limit (and to the
  next boundary while waiting or locked). Automatic state settlements keep task transitions
  and the rows current; no button or tap is needed to refresh. Deep Doze may stretch an
  automatic state update, but the countdown itself keeps ticking in the launcher and the
  accounting stays exact because every settle recomputes elapsed time from timestamp anchors.
- **The widget cannot go stale.** Updates are driven by several *independent* mechanisms,
  each of which alone recovers the full state on its next fire — so a midnight reset or a
  minute refresh never depends on a single alarm chain surviving:
  1. a state-aware one-shot driver (1s while tracking, minute-aligned otherwise),
     **re-armed before rendering** so a rendering failure cannot kill the chain;
  2. a self-perpetuating inexact repeating catch-all alarm that never needs re-arming and
     re-establishes the one-shot on every fire;
  3. a dedicated one-shot timer just past local midnight for the 00:00 reset;
  4. system-driven updates: the launcher's own `updatePeriodMillis` cycle, plus
     `DATE_CHANGED` / `TIME_SET` / `TIMEZONE_CHANGED` / `BOOT_COMPLETED` broadcasts — the
     date-flip broadcast fires the 00:00 reset at midnight even if every alarm was lost;
  5. the native widget Chronometer continues the visible countdown between state settlements,
     so the header never sits static and no manual refresh control is exposed.
- **Reliability.** State is committed synchronously to two mirrored preference files on every
  event (a corrupted primary file falls back to the mirror instead of resetting your day);
  reboot detection is redundant (BOOT_COMPLETED broadcast **and** a monotonic-clock-reset
  check, so a missed broadcast still recovers); limits can never be exceeded; two activities
  can never run simultaneously (verified by a randomized fuzz simulation of 80,000+
  operations).

## Troubleshooting (real-world phones)

- **Battery:** open the app once during setup and allow battery optimisation exemption when
  asked (this happens only once — there is no battery button elsewhere in the app). On
  MIUI/OneUI/OxygenOS also allow *autostart* and set the app to *No battery restrictions* —
  otherwise the OS may silently delay automatic widget updates.
- **Force-stopping the app** (or an OEM \"cleaner\" doing it) stops all background execution
  until you open the app again — this is an Android platform rule that no widget can bypass.
  Normal swiping away or closing the app is *fine*: tracking continues and the widget keeps
  updating.
- **No refresh button:** the widget settles automatically and its native Chronometer keeps
  the header countdown moving second-by-second between those settlements.

## Verification

- `bash run-tests.sh` — 2.2 million assertions in a pure-JVM suite covering every rule,
  for the shipped plan and for custom plans (including repair of corrupt stored plans):
  waiting state, midnight reset, switching semantics, auto-fallback, User Left, day rollover,
  same-day/cross-midnight reboot recovery, double-count prevention, clock jumps, timezone
  correctness, formatting, task splits, history/streak, recovery from User Left, and
  invariant fuzzing.
- CI (`.github/workflows/build.yml`) on every push: runs the engine suite, builds and
  signature-verifies the APK, then **statically verifies the shipped APK with the SDK's own
  tools** (`ci/apk-static-checks.sh`): manifest integrity, min/target SDK, launcher activity,
  permissions (incl. the *absence* of `INTERNET` — fully offline), the widget provider, the
  scrollable list service and the system-event receiver, widget metadata, all widget view
  resources, per-colour drawables, every application class in `classes.dex`, and a valid
  signature. The freshly built APK is committed back to this branch at
  `dist/24h-activity-tracker.apk` and attached to GitHub Releases.
- On KVM-capable runners (or via `[emulator]` in the commit message), CI additionally boots an
  Android 11 emulator and verifies the real product end-to-end through adb
  (`ci/emulator-script.sh`): fresh install → waiting → midnight start → selection → real-time
  accrual → switch preservation → Walk-limit fallback → User Left lockout → next-day reset →
  **`adb reboot`** → downtime accounting and resume, with screenshots of the actual widget
  render committed under `dist/screenshots/`.

## Project layout

```
app/src/main/java/com/timeline24/tracker/
  core/TrackerEngine.java   ← pure state machine (no Android imports): settle, select,
                            task splits, history/streak, User Left recovery
  core/Plan.java            ← immutable, validated task plan (shipped defaults + split parts)
  core/Fmt.java             ← \"5h 20m / 15h\", \"9h 40m remaining\", \"Starts in 08h 25m\"
  Tracker.java              ← persistence (mirrored), settlement, automatic update scheduling
  WidgetRenderer.java       ← root RemoteViews: header, native live countdown, banner and list
  WidgetService.java        ← list factory: settles, binds the rows, split-segment rendering
  MainWidgetProvider.java   ← widget provider (updates, timezone changes)
  TickReceiver.java         ← automatic settle tick (signature-guarded; live while tracking)
  TapReceiver.java          ← widget tap handling (not exported)
  SystemEventsReceiver.java ← boot/shutdown/date-change/time-set recovery net
  StartScreenActivity.java  ← onboarding: what the app does, how to use it, battery opt-out once
  MainActivity.java         ← compact task cards, streak chip, pinned add-widget action, settings
  CustomiseActivity.java    ← the in-app customisation screen (all settings, splits, recovery)
tools/tests/EngineTest.java ← JVM test suite
ci/emulator-script.sh       ← end-to-end adb verification on an emulator
build.sh / run-tests.sh     ← toolchain scripts (raw aapt2/ecj/d8/apksigner, no Gradle)
keystore/tracker.keystore   ← self-signed signing key (store/key pass: tracker24, alias: tracker)
```

## Privacy

Everything is local and offline. No accounts, cloud services, ads or analytics. No
`INTERNET` permission is requested at all.
