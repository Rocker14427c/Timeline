# 24-Hour Activity Tracker — Premium Android Widget

A lightweight, fully offline Android app whose **product is an interactive home-screen widget**
that tracks five daily activities inside a single 24-hour budget:

![Widget design](docs/design-preview.png)


| Activity | Icon        | Colour             | Daily limit |
|----------|-------------|--------------------|-------------|
| Walk     | Footprints  | Amber `#F5B942`    | 30 minutes  |
| Study    | Open book   | Coral red `#F06470`| 15 hours    |
| Eat      | Fork & knife| Emerald `#36B779`  | 30 minutes  |
| Sleep    | Moon        | Lavender `#A78BFA` | 6 hours     |
| Other    | Three dots  | Slate grey `#94A3B8`| 2 hours    |

The five limits total **exactly 24 hours**. Deep charcoal widget body (`#151923`), glass-like
rows, rounded progress bars whose fill always matches the activity colour, a glowing ring plus
`ACTIVE` pill on the running activity, check badges on completed ones, and a locked appearance
during waiting / user-left states. All five rows stay visible at practical (4×4) widget sizes.

## Getting the APK

- **GitHub Actions (recommended):** every push builds `dist/24h-activity-tracker.apk` —
  download it from the run's *Artifacts* section, or from the `dist/` folder on this branch.
- **Local:** `bash build.sh` (needs Android SDK with build-tools + a platform, JDK 8+, `zip`).

Install: `adb install -r 24h-activity-tracker.apk` (or sideload the file), then add the widget:
**long-press home screen → Widgets → 24H Tracker → drag the 4×4 widget out**.
The in-app screen shows the live widget render, designed-state previews and tap simulation.

## Behaviour contract (as implemented and verified)

- **Single runner.** Exactly one activity accumulates at any moment. Tap a circular icon on the
  widget to switch: the previous timer stops at the tap instant, the new one resumes its old
  progress. Tapping the active activity never resets it; completed activities cannot be
  selected again that day.
- **Automatic fallback.** When Walk/Study/Eat/Sleep reaches its limit, Other automatically
  resumes from its own progress. When Other reaches its 2-hour limit the day ends:
  **User Left ❌** — all timers stop, all buttons are disabled, everything stays locked until
  midnight, even if other activities still have unused time.
- **First install.** Installed mid-day, the widget waits: *Starts at 00:00*, a live countdown
  (*Starts in 08h 25m*), zeroed bars and disabled icons. At 00:00 all bars reset, all buttons
  enable and **Sleep starts from zero** — on every new day, including after User Left.
- **Reboot recovery.** Boot downtime is untracked time charged to Other (once), the previously
  active activity keeps its progress and automatically resumes after boot. If downtime
  exhausts Other, the day ends in User Left instead. A reboot crossing midnight splits the
  downtime at 00:00 across the two days' Other budgets, and the new day still starts with
  Sleep. Ordinary app closure, swipe-away and screen-off are *not* reboots — tracking simply
  continues (accounting is timestamp-based, not tick-based).
- **Refresh.** A minute-aligned exact alarm (~60 s) settles and repaints. Repaints are skipped
  while the screen is off (unless a state transition happened) for battery efficiency.
  Deep Doze may stretch one update to a ~9-minute system window; the accounting stays exact
  regardless, because every settle recomputes real elapsed time from wall-clock anchors.
- **Reliability.** One SharedPreferences file committed synchronously on every event; reboot
  detection is redundant (BOOT_COMPLETED broadcast **and** a monotonic-clock-reset check, so a
  missed broadcast still recovers); limits can never be exceeded; two activities can never run
  simultaneously (verified by a randomized fuzz simulation of 80,000+ operations).

## Verification

- `bash run-tests.sh` — 1.1 million assertions in a pure-JVM suite covering every rule:
  waiting state, midnight reset, switching semantics, auto-fallback, User Left, day rollover,
  same-day/cross-midnight reboot recovery, double-count prevention, clock jumps, timezone
  correctness, formatting, and invariant fuzzing.
- CI (`.github/workflows/build.yml`) on every push: runs the engine suite, builds and
  signature-verifies the APK, then **statically verifies the shipped APK with the SDK's own
  tools** (`ci/apk-static-checks.sh`): manifest integrity, min/target SDK, launcher activity,
  `BOOT_COMPLETED` permission, the *absence* of `INTERNET` (fully offline), widget provider +
  metadata, all 60+ widget view resources, all per-colour progress drawables, every
  application class in `classes.dex`, and a valid signature. The freshly built APK is
  committed back to this branch at `dist/24h-activity-tracker.apk`.
- On KVM-capable runners (or via `[emulator]` in the commit message), CI additionally boots an
  Android 11 emulator and verifies the real product end-to-end through adb
  (`ci/emulator-script.sh`): fresh install → waiting → midnight start → selection → real-time
  accrual → switch preservation → Walk-limit fallback → User Left lockout → next-day reset →
  **`adb reboot`** → downtime accounting and resume, with screenshots of the actual widget
  render committed under `dist/screenshots/`.

## Project layout

```
app/src/main/java/com/timeline24/tracker/
  core/TrackerEngine.java   ← pure state machine (no Android imports)
  core/Fmt.java             ← "5h 20m / 15h", "9h 40m remaining", "Starts in 08h 25m"
  Tracker.java              ← persistence, settlement, alarm scheduling
  WidgetRenderer.java       ← RemoteViews for every designed state
  MainWidgetProvider.java   ← widget provider (updates, timezone changes)
  TickReceiver.java         ← minute tick (signature-guarded)
  TapReceiver.java          ← widget tap handling (not exported)
  BootReceiver.java         ← BOOT_COMPLETED / ACTION_SHUTDOWN recovery
  MainActivity.java         ← live preview, designed-state previews, tap simulation
app/src/main/res/           ← widget layout, per-activity drawables (tools/gen-drawables.sh)
tools/tests/EngineTest.java ← JVM test suite
ci/emulator-script.sh       ← end-to-end adb verification on an emulator
build.sh / run-tests.sh     ← toolchain scripts (raw aapt2/javac/d8/apksigner, no Gradle)
keystore/tracker.keystore   ← self-signed signing key (store/key pass: tracker24, alias: tracker)
```

## Privacy

Everything is local and offline. No accounts, cloud services, ads or analytics. No
`INTERNET` permission is requested at all.
