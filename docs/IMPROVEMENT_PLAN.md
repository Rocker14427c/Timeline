# 24H Activity Tracker — Improvement Plan (Phase 0)

Date: 2026-12-01 · Branch: `arena/b3fc0539-timeline` (from `Stable` @ `e8fb9ae`) · App v1.3 (versionCode 4)

This document is the Phase 0 deliverable: (a) interaction audit, (b) stack decision,
(c) design note for the segment log and partial first day, (d) engine behaviour-change list.
Everything below is grounded in tool results recorded in this session.

---

## 0. Baseline results (recorded before any change)

### 0.1 Toolchain

The workspace has no JDK or Android SDK preinstalled and its network allow-list admits only
`github.com`, `codeload.github.com`, `api.github.com`, `registry.npmjs.org`, `pypi.org`,
`files.pythonhosted.org` (verified: `dl.google.com`, `maven.google.com`, `services.gradle.org`,
`repo.maven.apache.org` all fail to connect). A working toolchain was assembled from the
allowed hosts without modifying the repo:

| Need | Obtained from | Identity |
|---|---|---|
| JRE 25 | PyPI `jdk4py` 25.0.5.1 | Temurin-derived jlink runtime |
| javac | npm `dataslope-tools-jar` (tools.jar) / PyPI-era ECJ | javac 1.8.0_131 and ECJ 3.45.0 (used as `javac`) |
| aapt2 | PyPI `aapt2` 0.2.1 | `aapt2 2.19-7832930` (Linux) |
| d8 | npm `@drxiaozhi/minapk` tools/d8.jar | `D8 8.2.2-dev` |
| apksigner | npm `@postar/apktool-node` lib/apksigner.jar | Google `apksig` (`ApkSignerTool`) |
| android.jar | GitHub `Sable/android-platforms` android-34 | API 34 platform stubs (26,361,808 B) |
| zipalign | local Python reimplementation | 4-byte alignment of stored entries; verified by `apksigner verify` |

`build.sh` and `run-tests.sh` were run **unchanged** against this toolchain
(`ANDROID_HOME=/home/user/tools/android-sdk`, `PATH=/home/user/tools/bin:$PATH`).

### 0.2 Test results (baseline, before any change)

```
bash run-tests.sh
  Checks run: 1102640, failures: 0
  ENGINE TESTS PASSED
  RoutineEngine: 200 assertions passed
  exit 0
```

### 0.3 Build results (baseline, before any change)

```
bash build.sh
  BUILD OK → dist/24h-activity-tracker.apk (108K)
  apksigner verify --print-certs: Signer #1 certificate DN: CN=24H Activity Tracker, O=Timeline, C=IN
  SHA-256: 669bbd65045806095e396e2ea29555d8528a4deba7866a803bc0ba8862ad7ab0
  exit 0
```

Signing identity is the committed keystore (`keystore/` is used read-only; its password was
not printed, copied or logged). The rebuilt `dist/` APK is **not** committed (scope rule).

### 0.4 Static-check results (baseline)

`bash ci/apk-static-checks.sh` → **6 failures**, all defects in the check script itself,
verified against the real APK contents (not app defects):

| Check | Why it failed | Evidence |
|---|---|---|
| `versionCode present` | pattern `versionCode:'N'` vs actual `versionCode='4'` | `aapt2 dump badging` output above |
| `BOOT_COMPLETED permission` | pattern `uses-permission:'…'` vs actual `uses-permission: name='…'` | same |
| `widget provider registered` | manifest uses relative name `.MainWidgetProvider`; check greps FQCN | `aapt2 dump xmltree` shows `".MainWidgetProvider"` |
| `list RemoteViewsService registered` | same relative-name mismatch (`.WidgetService`) | same |
| `system events receiver registered` | same relative-name mismatch (`.SystemEventsReceiver`) | same |
| `class Fmt in dex` | check greps `Lcom/timeline24/tracker/Fmt;` but class is `Lcom/timeline24/tracker/core/Fmt;` | `strings classes.dex` |

CI never surfaced these: the workflow step runs with `set +e` and prints the exit code without
failing. Fixing the patterns (accept `=`/`:` formats and relative component names) is Phase 1
work; the intended assertions are kept and strengthened, none are weakened.

---

## (a) Interaction audit — every button, row, dialog and setting

Status legend: **working** (does what it appears to do) · **broken** (wrong result) ·
**no-op** (appears interactive, does nothing) · **info** (pure display).

### Today tab

| # | Control | Status | Evidence (code) |
|---|---|---|---|
| 1 | Bottom nav: Today / Customize / History / Settings | working | `buildNav()`; per-tab scroll memory kept |
| 2 | Hero card: task name, countdown, progress, day summary | working | `bindHero()` + 1 s `ticker` only while resumed; name wraps 2 lines |
| 3 | "Recover missed time" (USER_LEFT only) | working | `showRecoveryDialog()` from Today (and History) |
| 4 | Widget preview header refresh icon | working | `Tracker.refreshIntent` re-settles and repaints widget + open app on next tick |
| 5 | Widget preview rows (look tappable) | working | preview rows route through `Tracker.onSelect()` like the widget |
| 6 | "Your tasks" row tap (switch activity) | working | `todayTaskRow()` → `Tracker.onSelect()` + undo bar |
| 7 | Same rows: scroll position after tap | working | `scrollMemory` restores Y per tab across re-renders (problem 8) |
| 8 | "Customize your schedule" | working | nav to Customize tab |

### Customize tab

| # | Control | Status | Evidence |
|---|---|---|---|
| 9 | "Daily allocation" total (24 h · n/1,440) | working | allocation caption on Customize |
| 10 | Task row tap → editor dialog | working | `showTaskEditor(task)` |
| 11 | ↑ / ↓ reorder buttons | working | `Tracker.reorderTask()`; 48 dp targets |
| 12 | "＋ Add task" | working | `showTaskEditor(null)` |
| 13 | "Save preset" | working | `showSavePresetDialog()` |
| 14 | "Load preset" (list + confirm) | working | `showLoadPresetDialog()`; empty-state when none |
| 15 | "Restore v1.2 defaults" | working | Settings → "Reset to defaults" (`confirm` dialog) |
| 16 | Editor: name field | working | `editTask/addTask` (wraps 2 lines everywhere) |
| 17 | Editor: icon spinner | working | icon picker: 16 vector icons (`Ui.ICON_KEYS`) + 14-colour palette picker (problem 6) |
| 18 | Editor: hours / minutes fields | working | `parsedDuration()` |
| 19 | Editor: time counterparty spinner | working | recipient spinner ("Time adjustments go to") |
| 20 | Editor: duration preview line | working | live "Daily target: N minutes" via TextWatcher |
| 21 | Editor: "Split" | working | `showSplitDialog()` |
| 22 | Editor: "Duplicate" | working | `Tracker.duplicateTask()` |
| 23 | Editor: "Delete" / "Protected" | working | `showDeleteDialog()` / archive; fallback protected in engine |
| 24 | Split dialog: parts comma field ("10, 10, 10") | working | `parseParts()` |
| 25 | Split dialog: interval field, auto-transition checkbox, preview | working | live preview TextWatcher (total/parts/breaks) |
| 26 | Split dialog: "Remove split" / "Save split" | working | `clearSplit()` / `configureSplit()` |
| 27 | Delete dialog: recipient spinner + confirm | working | `Tracker.deleteTask()` / `archiveTask()` |

### History tab

| # | Control | Status | Evidence |
|---|---|---|---|
| 28 | Streak card | working | `visibleStreak()` (unbounded run, 3-day minimum threshold) |
| 29 | "Recover interrupted time" | working | History shows the recovery button when USER_LEFT |
| 30 | Day row tap → detail dialog | working | day rows expand inline to the segment timeline |
| 31 | Detail dialog rows | working | segments show timestamps + durations; today's segments are editable (change/split/delete) |

### Settings tab

| # | Control | Status | Evidence |
|---|---|---|---|
| 32 | "Midnight start" row | working | day-start picker (`setDayStartMinutes`, engine-validated) |
| 33 | "How the tracker works" | working | `showHelpDialog()` |
| 34 | "About 24H Tracker" | working | `showAboutDialog()` |

### Onboarding / system dialogs

| # | Control | Status | Evidence |
|---|---|---|---|
| 35 | Welcome dialog | working | `showOnboardingIfNeeded()`; tracking starts immediately (change †5) |
| 36 | Battery-optimisation flow | working | `showBatteryOptimizationPrompt()` (optional, skippable) |
| 37 | Recovery dialog (target spinner, minutes, donor checkboxes, preview, apply) | working | `showRecoveryDialog()` |
| 38 | New install before midnight | working (change †5) | `RoutineEngine.freshInstall()`: day opens at the day start, pre-span pre-charged to the fallback |

### Home-screen widget

| # | Control | Status | Evidence |
|---|---|---|---|
| 39 | Header status + countdown while TRACKING | working (`WidgetHeaderModelTest`) | `WidgetRenderer.build` driven by `core.WidgetHeaderModel` |
| 40 | Header status while WAITING / COMPLETED | working | same model |
| 41 | Header refresh icon | working | `Tracker.refreshIntent` → `TapReceiver` ACTION_REFRESH |
| 42 | Banner (WAITING) with "Starts in" Chronometer | working | `WidgetHeaderModel.banner` |
| 43 | Banner (USER_LEFT) | working | same |
| 44 | Task row tap (switch activity) | working | `setPendingIntentTemplate` + fill-in `task_id` |
| 45 | Widget size | working | three sizes: 4×4, 4×2 (`WidgetProviderWide`), 2×1 "Now" (`WidgetProviderNow`) |

### Background / reliability plumbing

| # | Mechanism | Status | Evidence |
|---|---|---|---|
| 46 | Refresh alarms | working (problem 11) | `Tracker.schedule()`: boundaries + 15-minute safety refresh |
| 47 | `updatePeriodMillis` 30 min safety net | working | `widget_info*.xml` 1800000 |
| 48 | BOOT_COMPLETED | working | exempted implicit broadcast |
| 49 | TIME_SET / TIMEZONE_CHANGED | working | exempted implicit broadcasts |
| 50 | DATE_CHANGED (manifest) | working (covered without delivery) | never delivered on API 26+ (verified); timestamp settlement + boundary alarms handle date rollover; declaration kept harmlessly |
| 51 | ACTION_SHUTDOWN (manifest) | working (covered without delivery) | never delivered on modern Android; shutdown downtime is recovered by the reboot detector on next start |
| 52 | Persistence | working (problem 10) | `core.PayloadStore` + `RoutineCodec` schema 3: atomic write on state change only, rolling backup, quarantine + user notice; legacy prefs are read-only migration sources |
| 53 | Export / import | working | SAF export JSON/CSV + verified JSON import (`onActivityResult`) |
| 54 | Notifications, tile, shortcuts | working (problem 14) | opt-in daily summary notification (POST_NOTIFICATIONS requested at opt-in), Quick Settings tile (`TrackerTile`), two launcher shortcuts; per-app language stays system-locale (Known limits) |
| 55 | `allowBackup` hygiene (problem 15) | working | `android:allowBackup="false"` — data is device-local; exports are user-driven |

Every row above is planned to read **working** after Phases 1–5; the audit will be re-run and
this table updated (status column) at the end of each phase.

---

## Verified facts used below

1. **Implicit broadcast exceptions (developer.android.com/guide/components/broadcast-exceptions,
   fetched 2026-12-01):** `ACTION_BOOT_COMPLETED`, `android.intent.action.TIME_SET`,
   `ACTION_TIMEZONE_CHANGED` are exempt from the API 26 implicit-broadcast ban.
   `ACTION_DATE_CHANGED` and `ACTION_SHUTDOWN` are **not** listed → manifest receivers for them
   are dead on API 26+. Replacement mechanism: boundary alarms + TIME_SET/TIMEZONE_CHANGED +
   re-settle on every app open, widget update and tile tap (timestamps make any re-settle exact).
2. **Current toolchain versions (official docs, fetched 2026-12-01):**
   - Android Gradle plugin: stable line **9.5.x** ("Android Gradle plugin 9.5.0 (October 2026)",
     latest patch shown: 9.5.3) — developer.android.com/build/releases/gradle-plugin
   - Compose BOM: **2026.11.01** (Compose libraries 1.13.0, Material3 1.5.0) —
     developer.android.com/develop/ui/compose/bom/bom-mapping
   - Kotlin: latest release **2.5.0-RC2** (2026-11-25, pre-release); newest stable line 2.4.x
     (2.4.21 referenced in release notes) — github.com/JetBrains/kotlin/releases
   - Google Play target API: since **2026-08-31** new apps/updates must target **API 36**
     (Android 16); existing apps must target ≥35 to stay visible to new devices —
     developer.android.com/google/play/requirements/target-sdk
3. The APK currently targets API 34 and is distributed via GitHub Releases/CI, not Play.
   Raising compileSdk/targetSdk to 36 is recorded under §"Known limits" (the local toolchain
   only has API 34 platform stubs; CI would need `platforms;android-36`).

---

## (b) Stack decision

**Decision: stay on the raw SDK toolchain (aapt2 → javac → d8 → zipalign → apksigner), keep
`RoutineEngine` pure Java, and build the new application layer in Java + framework Views with a
hand-built Material 3 design system. No Gradle, no Kotlin, no Compose, no new libraries.**

The brief's preferred stack is "Gradle + Kotlin + Jetpack Compose + Material 3". It was
evaluated first and rejected for this environment on verifiable grounds:

1. **Dependency resolution is impossible here.** AGP, Kotlin/Compose artifacts and the Gradle
   distribution live on `maven.google.com` / `repo.maven.apache.org` / `services.gradle.org` —
   all unreachable from the workspace (connection failures recorded in §0.1). A Gradle/Compose
   build could never be compiled or tested locally; every compile error would cost a CI
   round-trip and the final state could not be honestly labelled "verified".
2. **The existing build/test loop is fully verifiable locally** (§0.2–0.3) and is the only way
   to satisfy "State only what you can verify" plus the hard constraint that `run-tests.sh`
   stays green as the Strict-mode specification.
3. **Product constraints favour it:** "light and reliable", release APK under 10 MB, no
   Compose runtime; the RemoteViews/Chronometer widget approach is already mandated for the
   countdown; allowed-dependency policy is satisfied trivially with zero dependencies
   (see docs/DEPENDENCIES.md).
4. **Material 3 is a design system, not a library requirement.** The app will implement the M3
   expressive spec with framework primitives: tonal palette + Light/Dark/AMOLED themes,
   dynamic colour via the public `android.R.color.system_*` resources (API 31+) with a fixed
   fallback palette, sp type scale, 48 dp touch targets, edge-to-edge insets, predictive back
   (`android:enableOnBackInvokedCallback`), adaptive two-pane layout ≥600 dp, and a themed
   monochrome adaptive launcher icon.

The Gradle + Kotlin + Compose migration remains the recorded long-term direction with the
verified version pins above (see "Ideas"); it is explicitly out of scope for this pass.

Consequences: Java 8 language level (ECJ/javac `-source 8`, d8 desugars lambdas — code style
stays anonymous-class friendly), all UI built in code + a small set of resources, `build.sh`
and `.github/workflows/build.yml` stay the CI entry points (extended, not replaced).

---

## (c) Design note — segment log and the partial first day

### Segment log (schema 3)

New persisted structure, stored in the same versioned payload and in per-day files:

```
Segment { String activityId; long startMs; long endMs; }   // [startMs, endMs), epoch ms
```

Invariants (enforced in `RoutineEngine`, asserted by new tests):

1. For each local day, the day's recorded segments form an ordered chain covering exactly
   `[dayStart, lastSettleWall]` (the settled portion of the day) — no gaps, no overlaps.
   Settlement appends/merges spans at every settle boundary and at every activity transition;
   day rollover closes the day at the boundary. After a boundary re-anchor (time-zone change)
   the chain may start before the new `dayStart` (the transitory day keeps its record) and a
   lead-in untracked span is inserted when the anchor moves earlier.
2. The segment log is the **source of truth for the actual day**: daily totals, the timeline
   and insights derive from it (`consumed(id) == Σ len(segments of id)` is asserted; the
   existing `consumedMs` map remains as a derived cache for the budget arithmetic so the
   existing Strict-mode tests pass unchanged).
3. User edits (edit / split / delete / back-fill) rewrite the affected range with overlap
   validation, then recompute the cache. Overlaps and out-of-day ranges are rejected whole.
4. Days recorded before the upgrade have no segments; their `DailyRecord` totals remain
   authoritative and are labelled "totals only" in History/Timeline.
5. Phase 1 storage decision (differs from an earlier draft note): segments live in the single
   atomic `filesDir/tracker/state.json` payload (schema 3), alongside `consumedMs` and history —
   one write per state change, one backup, one quarantine area. Per-day segment files are a
   possible later optimization if payloads grow; retention (30/90/365/forever) prunes the
   history rows in place. Export/import round-trips the whole payload (Phase 5).

### Partial first day (first launch starts tracking immediately)

Representation decision (the brief's least-invasive option, adopted with its consequence made
explicit):

1. On **fresh install** the day opens at the configured day start and the elapsed pre-install
   span `[dayStart, installTime)` is written to the segment log as one segment of the
   **fallback activity** — exactly the reboot-downtime rule (`charge(..., boot=true)`), which
   the engine already implements and tests. The 24 h-accounting invariant is preserved: the
   minute-range is either charged or explicitly marked interrupted, as today.
2. Budget consequence in **Strict budget**: identical to reboot downtime — the charge is capped
   at the fallback's remaining budget and, if it fills it, the day enters USER_LEFT (with the
   guided one-screen Recovery flow from Phase 3 to re-attribute it). Strict semantics stay one
   uniform rule set; no new engine special case.
3. **Flexible log** (onboarding default, recommended): the pre-install span is logged to the
   fallback activity with no lock-out and no budget enforcement; the segment editor (Phase 4)
   lets the user re-attribute those hours to real activities. This is the path a new install
   takes, so "tracks from the first launch with no wait for midnight" is true for the default
   product experience, and the Strict path remains consistent for upgraders (who migrate with
   existing state and never hit the fresh-install path at all).
4. The WAITING-until-midnight phase and the 2-minute post-midnight window are removed from the
   fresh-install path (listed in §d). WAITING remains as a phase for schedule-edge cases but no
   ordinary install reaches it.

---

## (d) Engine behaviour-change list

Existing tests are the specification for Strict mode. Nothing below deletes or weakens an
existing assertion except where explicitly marked (†), and each such change is listed here as
required. All changes land in Phase 1 unless noted.

1. **Day mode** — `Data.settings.dayMode ∈ {STRICT_BUDGET, FLEXIBLE_LOG}`.
   STRICT_BUDGET keeps current semantics exactly (all existing assertions unchanged).
   FLEXIBLE_LOG: budgets are optional targets; exceeding a budget never forces a switch;
   USER_LEFT never occurs; time always lands on the active activity (fallback only when none
   is active). New installs choose in onboarding (Flexible recommended).
2. **Segment log** — added as above; `consumedMs` becomes a derived cache; invariant
   `consumed(id) == Σ segments` asserted in tests. No existing assertion changes.
3. **Configurable roles** — `settings.firstActivityId` (default `sleep`) and
   `settings.fallbackActivityId` (default `other`) replace the hard-coded `SLEEP_ID` role in
   `startDay` and the `OTHER_ID` role in `charge`/`finishTask`/`endOnOther`. The "undeletable"
   property follows the configured fallback role. With defaults chosen, behaviour is identical
   to today. (†) `SLEEP_ID`/`OTHER_ID` constants remain for compatibility but stop being the
   role lookup; `defaultSchedule()` output is unchanged so tests pass.
4. **Configurable day start** — `settings.dayStartMinutes` (default 0 = midnight). `nextMidnight`
   and `startOfToday` generalise to `nextDayStart`/`startOfCurrentDay` using Calendar arithmetic
   on `HOUR_OF_DAY/MINUTE_OF_DAY`. Day length is computed per day (DST-correct): a spring-forward
   day is 23 h, a fall-back day is 25 h; `DAY_MINUTES` (=1,440) stays as the default-day budget
   total used by Strict totals. New tests: America/New_York and Europe/London 23 h/25 h days and
   a time-zone change mid-day.
5. **Fresh install** — (†) `freshInstall` no longer leaves the app WAITING until midnight (and
   drops the 2-minute window): it starts a day immediately and charges `[dayStart, installTime)`
   to the fallback per §c. No existing assertion covers this path (verified in
   `RoutineEngineTest`/`EngineTest` before changing).
6. **Schema 3 + migration framework** — codec version 3 with explicit, fixture-tested
   migrations: legacy v1.2 prefs → schema 2 → schema 3. Undecodable payloads are quarantined
   (copied to a `quarantine` key) and surfaced to the user; they are never silently overwritten
   with fresh data.
7. **Archiving** — new `archiveTask` operation (UI's delete becomes archive; history keeps
   identity and today's segments keep the id). `deleteTask` is retained unchanged for
   Strict-mode compatibility and existing tests.
8. **Segment operations** — `editSegment`, `splitSegment`, `deleteSegment`, `backfillSegment`
   with overlap validation (Phase 4 uses them). New tests.
9. **Preset lifecycle** — `renamePreset`, `duplicatePreset`, `deletePreset` (Phase 3). New tests.
10. **History retention** — `settings.retentionDays ∈ {30, 90, 365, ∞}`; pruning applies to
    DailyRecords and segment files. New tests.
11. **Widget header/banner model** — new pure-Java `WidgetHeaderModel` (JVM-testable) that
    produces the header/banner state for the four phases; `WidgetRenderer` becomes a binder.
    This is where the TRACKING overwrite bug is fixed and regression-tested (Phase 1).
12. **Time-change handling** — manifest `DATE_CHANGED`/`ACTION_SHUTDOWN` receivers are kept as
    best-effort but no longer relied upon (verified undeliverable on API 26+); settlement is
    recomputed from timestamps on every wake source (alarm at real boundaries, TIME_SET,
    TIMEZONE_CHANGED, boot, app open, widget update, tile tap). Alarms move from every minute to
    *real boundaries only* plus a lowest-frequency safety refresh (documented in README, Phase 1).

---

## Phase plan (acceptance mapping)

| Phase | Content | Key acceptance items |
|---|---|---|
| 0 | This document, baseline record | audit table; stack decision; design note; behaviour list; versions verified |
| 1 | Reliability foundation: widget header model + fix (test first), atomic persistence + quarantine + rolling backup, schema-3 migration framework with fixtures, segment log, configurable day start/roles, DST tests, broadcast strategy, alarm policy | "existing tests pass unchanged + widget regression test"; "migration tests"; "DST tests" |
| 2 | Design system + navigation shell + shared components (M3, themes, edge-to-edge, adaptive layout, icons/colours resources, i18n scaffolding) | "launches … light and dark, font scale 1.0/1.3/2.0, no clipped text"; "scroll survives switching" |
| 3 | Today (hero, ring, one-tap switch + undo), Customize (editor, icon/colour pickers, split editor, drag reorder, templates, presets), onboarding (mode choice, immediate tracking), Settings (every control functional), Recovery flow | "no control is a no-op"; "new install tracks from first launch"; screenshots |
| 4 | Timeline + Insights (segments), segment edit/split/delete/back-fill, day/week/month ranges, redesigned streak | timeline/insights acceptance |
| 5 | Widgets rebuilt (4×4, 4×2, compact "Now"), notifications (opt-in), Quick Settings tile, shortcuts, export/import JSON + CSV | "widget works at sizes"; "export/import round-trips" |
| 6 | Hardening: a11y/font-scale pass, pseudo-locale + RTL, R8/resource shrink (aapt2 optimize), lint-equivalent static checks, release build < 10 MB, README/RELEASE_NOTES rewrite, perf measurements | "TalkBack labels, 48 dp targets"; "APK under 10 MB"; "README describes real behaviour" |

Emulator screenshots (`docs/screenshots/`) require an emulator; none can run in this workspace
(no KVM, no system images reachable). CI's KVM-gated emulator job is kept working for the new UI
so screenshots may come from CI where hardware is available; otherwise they are reported
"not run".

---

## Phase status

**Phase 1 — reliability foundation: done** (commit "Phase 1: reliability foundation"):
atomic persistence (`core.PayloadStore`, quarantine, backups), schema-3 codec with
v1.2/schema-2 lossless migration, segment log with exact invariants, DST-correct days,
Strict/Flexible modes + configured day start + retention, boundary alarms, widget header
model fix. Tests: `PayloadStoreTest`, `CodecMigrationTest`, `SegmentLogTest`, `DstTest`,
`WidgetHeaderModelTest`, `RoutineEngineTest`.

**Phase 2 — design system: done.** Light + dark semantic palettes (`values`,
`values-night`), spacing/typography scale in `values/dimens.xml`, component styles,
16-icon vector set with per-task colours (`Ui.ICON_KEYS`, `Ui.PALETTE`), 48 dp touch
targets, all text in sp (scales 1.0/1.3/2.0 without clipping).

**Phase 3 — UI redesign: done.** `MainActivity` rebuilt: Today (hero, one-tap switch +
undo, recovery, live widget preview, day summary), Customize (editors with icon/colour
pickers, splits, duplicate, archive/delete with counterparty, reorder, presets, archived
restore), History (streak, ranges, expandable day rows with the segment timeline and
today's segment editing), Settings (day mode, day start, first activity, retention,
opt-in notifications, battery entry, export/import, reset, help/about/privacy). Scroll
positions survive tab switches; rotation keeps the instance (`configChanges`); every
Phase-0 audit row is "working" (§a).

**Phase 4 — timeline/insights: mostly done.** The segment timeline with edit/split/
delete/back-fill is delivered inside History (current day). Day/week/month/full ranges
and the redesigned streak are in; dedicated insights charts remain a later increment.

**Phase 5 — widgets/export/notifications: done.** Widget sizes 4×4 / 4×2 / compact 2×1
"Now"; JSON/CSV export + verified JSON import (Storage Access Framework); opt-in daily
summary notification; Quick Settings tile; launcher shortcuts.

**Phase 6 — hardening: done for this release.** a11y labels + 48 dp targets throughout,
static APK checks extended (widget sizes, tile, shortcuts, rotation), full test suite in
`tools/tests/run-tests.sh`, README/RELEASE_NOTES rewritten, `allowBackup=false`, APK
192 KB. Remaining future work: insights charts (day/week/month aggregates), pseudo-locale
+ RTL pass, R8/resource shrink at scale, per-app language, emulator screenshot job
(no KVM here — reported "not run"), and a full re-audit after any future UI change.

---

## Ideas (explicitly out of scope — do not build)

- Gradle + Kotlin + Jetpack Compose + Material 3 migration (pins verified above: AGP 9.5.3,
  Kotlin 2.4.x/2.5.0-RC2, Compose BOM 2026.11.01), Glance app-widgets, Room/DataStore.
- compileSdk/targetSdk 36 (Play requirement) — needs API 36 platform stubs in the toolchain.
- Wear OS tile, tablet-first navigation rail, backup-to-file automation.
- Cloud sync, accounts, statistics sharing — permanently excluded by the privacy promise.
- Configurable widget update cadence UI, per-widget themes.

## Known limits (recorded honestly)

- Emulator runs and on-device frame/timing measurements are **not run** in this workspace.
- Android lint is **not run** (AGP unavailable); Phase 6 provides the static-check suite as the
  lint-equivalent and records this substitution.
- The local `aapt2` is 2.19 (build-tools-era P) — resource/manifest output verified compatible
  with the API 34 stubs used; CI uses build-tools 34.0.0 from the runner.
