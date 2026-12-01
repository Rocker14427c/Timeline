# 24H Activity Tracker — Improvement Plan

Date: 2026-12-01 · Branch: `arena/247aa67f-timeline` (session-fixed branch; forked from the same
commit as `Stable` = `e8fb9aed`). Scope: product brief of 2026-12-01. Application id and signing
identity are preserved so installed copies upgrade in place.

> Session note: the brief asked for a local branch `improve/ux-overhaul` created from `stable`.
> This session runs on the fixed branch `arena/247aa67f-timeline` (branched from the same
> commit), so all work happens there and commits reference the same base. No other branch is
> touched.

## 1. Baseline verification record (Phase 0)

| Item | Result | Evidence |
|---|---|---|
| Engine JVM tests (as shipped) | **PASS** | `run-tests.sh` (offline toolchain, see below): `EngineTest: Checks run: 1102640, failures: 0`; `RoutineEngineTest: 200 assertions passed` |
| `build.sh` APK build | **NOT RUN** | No Android SDK, no `aapt2/d8/zipalign/apksigner`, and no network route to `dl.google.com` in this environment (see §3). The APK build runs in CI (`ubuntu-latest` ships the Android SDK). |
| Emulator / device checks | **NOT RUN** | No emulator or device in this environment. |
| Static checks (`ci/apk-static-checks.sh`) | **NOT RUN** | Requires a built APK. |

Offline toolchain used for JVM verification (this sandbox only; not committed, `.gitignore`d):

- `jdk4py` (PyPI, ActiveViam — "A JDK shipped in a Python package", Temurin-25 whitelisted JRE) as the `java` runtime.
- OpenJDK 8 `tools.jar` from the npm package `dataslope-tools-jar` (GPL-2.0 + Classpath exception,
  unmodified upstream artifact) driving `com.sun.tools.javac.Main` as the compiler.
- JetBrains `intellij-community` Git blob `java/mockJDK-1.8/jre/lib/rt.jar` (compile-time API
  signatures only; tests execute on the real JDK 25).
- API stubs for `java.text` / `java.time.ZoneId` under `tools/stubs/` (signatures only; the real
  classes are used at runtime).

`run-tests.sh` detects a system JDK first and uses it unchanged; the offline path is only a
fallback (`JAVA_HOME`/`JAVAC_JAR`/`RT_JAR`). CI behaviour is unchanged.

## 2. Verified toolchain / market facts (checked 2026-12-01)

| Fact | Status | Source |
|---|---|---|
| Android Gradle Plugin | Latest stable **AGP 9.4.1** (2026-09-18; compatibility: Gradle 9.6.0, build-tools 36.0.0, JDK 17, max API 37). | [developer.android.com/build/releases/agp-9-4-0-release-notes](https://developer.android.com/build/releases/agp-9-4-0-release-notes) |
| Kotlin | Latest stable **2.4.21** (2026-10-08). | [kotlinlang.org/docs/faq.html](https://kotlinlang.org/docs/faq.html) |
| Compose BOM | **2026.11.01** listed as current on the BOM reference page; setup guide still names 2026.09.00. Compose 1.12 (BOM 2026.08.00) requires compileSdk 37 + AGP 9.1.2+. | [developer.android.com/develop/ui/compose/bom](https://developer.android.com/develop/ui/compose/bom) |
| Google Play target API | Since **2026-08-31** new apps/updates must **target API 36 (Android 16)**; existing apps need API 35+ to stay visible to new users. | [support.google.com …/11926878](https://support.google.com/googleplay/android-developer/answer/11926878?hl=en) |
| Android SDK on CI | GitHub `ubuntu-latest` runners ship the Android SDK (build-tools, platform) at `/usr/local/lib/android/sdk`, which is what `build.sh` auto-detects. | repo `build.sh` fallback path; GitHub runner images |

Consequence: `targetSdkVersion` must rise **34 → 36** (and `minSdkVersion` stays 26). `build.sh`
falls back to `sdkmanager "build-tools;36.0.0" "platforms;android-36"` and CI installs them the
same way. This does not change app behaviour beyond the platform-enforced changes (notably
edge-to-edge on Android 15+; predictive back; `ACTION_SHUTDOWN`/implicit-broadcast restrictions).

## 3. Stack decision (Phase 0 deliverable)

**Decision: keep the existing, proven raw-SDK build (`build.sh`: `aapt2 → javac → d8 → zipalign → apksigner`) with `android.app.Activity` + hand-rolled Android Views, and hand-roll a Material 3 “look” in code. Do NOT migrate to Gradle/Kotlin/Compose in this session.**

Rationale (evidence, not taste):

1. **Nothing Android can be compiled in this sandbox.** The Android SDK, `aapt2`, `d8`,
   `apksigner` and Gradle/their Maven repositories (`dl.google.com`, `repo.maven.apache.org`,
   `services.gradle.org`) are unreachable (connection refused/timeout on every attempt). The
   allowed hosts are `github.com`, `codeload.github.com`, `api.github.com`, `registry.npmjs.org`,
   `pypi.org`, `files.pythonhosted.org`. A Gradle/Compose rewrite would therefore be shipped
   **never compiled once** by anyone before CI, and CI iterates at 10–20 minutes per attempt —
   an unacceptable risk of delivering a broken app for what is otherwise a working one.
2. The engine/persistence/widget logic (where the brief’s P0 reliability work lives) is
   Android-free and is fully verifiable here; it is written/kept in Java and unit-tested on the
   JVM. A Compose rewrite adds ~zero value to that layer.
3. The raw build keeps **zero external dependencies** — nothing to download, nothing to audit,
   APK stays ~1 MB, `run-tests.sh` stays JDK-only, and CI (`ubuntu-latest`) already builds and
   signs this exact pipeline green on every push to this branch.
4. Kotlin application-layer code (“may be Kotlin”) would force a second compile toolchain
   (kotlin-compiler via Gradle/Maven) that is equally unavailable here; Java on the existing
   pipeline is equally expressive for a Views-based UI.

What is done instead of the Compose migration (see §7 and phases):

- Material 3 tonal palette implemented by hand (fixed fallback palette + wallpaper-derived
  dynamic colour via `android.R.color.system_*` on API 31+, AMOLED + light + dark variants).
- Edge-to-edge insets, predictive back (`OnBackInvokedCallback` on API 33+), two-pane layout at
  ≥600 dp width, adaptive icon (monochrome layer), 48 dp targets, sp text, RTL, TalkBack labels.
- No new libraries at all; Glance not adopted (direct `RemoteViews` retained); DataStore/Room not
  adopted (mirrored SharedPreferences retained, with the §6 reliability redesign).

**What is lost by not choosing Compose** (honest list): Compose’s recomposition model,
`material3-adaptive`, Compose previews, shared-element transitions, and the conventional
long-term maintainability of a Compose codebase. If the project later gains reliable network
access to `dl.google.com` + a local SDK, a migration remains possible: the engine, persistence,
migration and segment code are UI-agnostic and can be reused by any toolkit. That migration is
tracked under *Ideas* (§12), not silently half-done.

**Policy consequence:** the acceptance item “app launches and works on an emulator at 360×800,
411×914 and 600 dp+ in light/dark at font scale 1.0/1.3/2.0 with screenshots in
docs/screenshots/” **cannot be produced in this environment** and is reported as such; CI’s
`emulator-script.sh` smoke test is the only runnable substitute. No screenshots are fabricated.

## 4. Interaction audit (Phase 0 deliverable)

Status legend: **working** = behaves as intended today (verified by reading the wiring);
**broken** = behaves incorrectly; **no-op** = control does nothing; **cosmetic** = works but is
not fit for purpose. Evidence is file:line on commit `e8fb9aed`.

### 4.1 Shell / navigation

| # | Control (location) | Status | Evidence / note |
|---|---|---|---|
| 1 | Tab bar Today/Customize/History/Settings | working | `MainActivity.java:159-176`; rebuilds scroll root, keeps `selectedTab` in instance state |
| 2 | `renderTab()` full ScrollView rebuild on every refresh | broken | `MainActivity.java:186-204` — scroll position resets on every switch/action (problem 8) |
| 3 | 1 s ticker (`ticker`) | cosmetic | `MainActivity.java:78-112` — fine while resumed on Today only; but whole screen recomposed otherwise |

### 4.2 Today tab

| # | Control | Status | Evidence / note |
|---|---|---|---|
| 4 | "NOW TRACKING" live card (icon/task/countdown/progress) | working | `renderHome` 207-274; `updateLiveReadout` 1089+ updates in place |
| 5 | Task rows (tap to switch) | cosmetic | `addHomeTask:308` — tap silently ignored when locked/complete; no feedback |
| 6 | "Recover missed time" button (USER_LEFT only) | working | `renderHome:248-254` → `showRecoveryDialog` |
| 7 | Widget preview rows | **no-op** | `renderWidgetPreview:275-296` — rows get an empty `setOnClickListener {}`; look tappable, do nothing (problem 3) |
| 8 | "Customize your schedule" button | working | `renderHome:268-273` |
| 9 | Task switch semantics (one active, fall-through to Other) | working | engine `select`/`charge`; covered by `RoutineEngineTest` |

### 4.3 Customize tab

| # | Control | Status | Evidence / note |
|---|---|---|---|
| 10 | Daily-allocation header row | working (informational) | `renderCustomize:340` |
| 11 | Task list item → task editor dialog | working | `addEditorTask:374` → `showTaskEditor:399` |
| 12 | ↑ / ↓ reorder buttons | cosmetic | `addEditorTask:392-397` — 34×26 dp targets; no 48 dp; error surfaces as a toast |
| 13 | "＋ Add task" | working | `renderCustomize:353-358` → `showTaskEditor(null)` |
| 14 | "Save preset" / "Load preset" | working | `showSavePresetDialog` / `showLoadPresetDialog` (645-676); rename/duplicate/delete of presets missing |
| 15 | "Restore v1.2 defaults" | working | `confirmRestoreDefaults:634` (confirmed dialog, engine keeps history/presets) |
| 16 | Task editor (name, icon Spinner, h/min EditTexts, donor Spinner) | cosmetic | `showTaskEditor:399-493` — 9-11 sp text, spinner + text-box UX (problem 7) |
| 17 | Task editor Split button | working | → `showSplitDialog:523` |
| 18 | Task editor Duplicate button | working | `Tracker.duplicateTask` |
| 19 | Task editor Delete button | working | `showDeleteDialog:601` (confirm; Other protected) |
| 20 | Split dialog: comma-separated parts text box, interval text box, automatic CheckBox | cosmetic | `showSplitDialog:523-601` — comma "10, 10, 10" input (problem 7); logic correct |
| 21 | "Remove split" neutral button | working | `showSplitDialog` (visible only when split) |
| 22 | Preset rename / duplicate / delete | **missing** | presets can only save/load; no rename/delete (target state requires it) |

### 4.4 History tab

| # | Control | Status | Evidence / note |
|---|---|---|---|
| 23 | History list rows (view only) | working | `renderHistory:677`; 14-day cap, per-task totals only |
| 24 | History detail dialog | working | `showHistoryDetail:720` |
| 25 | Segment timeline view / edit / split / back-fill | **missing** | no segment data exists to render (problem 13) |
| 26 | Insights (week/month totals, plan vs actual, averages) | **missing** (problem 13) | derived from totals only; no drill-down |
| 27 | Streak display | working (as designed) | `visibleStreak` — only after 3 qualifying days |

### 4.5 Settings / onboarding

| # | Control | Status | Evidence / note |
|---|---|---|---|
| 28 | "Midnight start" descriptive text | broken | `renderSettings:837-854` — **there is no setting here** (problem 2) |
| 29 | "How the tracker works" | working | `showHelpDialog` |
| 30 | "About 24H Tracker" | working | dialog with version string |
| 31 | Onboarding (one-shot AlertDialog; "Skip permission" / "Allow & start") | cosmetic | `showOnboardingIfNeeded:858` — fire-and-forget dialog; no mode choice (Strict vs Flexible); first-launch doesn't start tracking mid-day (problem 4) |
| 32 | Battery-optimization prompt (one-time, optional) | working | `requestBatteryOptimizationExemptionOnce:887` — kept per product decision |

### 4.6 Widget & alarms

| # | Control | Status | Evidence / note |
|---|---|---|---|
| 33 | Widget header countdown while TRACKING | **broken** | `WidgetRenderer.build:33-57` — header chain has no TRACKING branch; falls into `else { "User Left" }` and hides countdown (problem 1) |
| 34 | Widget WAITING banner + countdown | working | `WidgetRenderer` WAITING branch |
| 35 | Widget USER_LEFT banner ("Resets at 00:00") | working | `WidgetRenderer` USER_LEFT branch |
| 36 | Widget COMPLETED state | working | sets "Day complete ✓" |
| 37 | Widget rows tap → switch activity | working | `WidgetService` fill-in intent → `TapReceiver` |
| 38 | Widget refresh (header button) | working | `Tracker.refreshIntent` → `TapReceiver` → syncAndRender |
| 39 | Minute tick alarm | cosmetic | `Tracker.schedule:360-377` — arms a **wake-up alarm ≤60 s** whenever any widget exists although the Chronometer renders seconds (problem 11) |
| 40 | Boot/time/timezone receivers | cosmetic | manifest declares `ACTION_SHUTDOWN`, `TIME_SET`, `TIME_CHANGED`, `DATE_CHANGED`, `TIMEZONE_CHANGED` manifest-first (problem 10) |

### 4.7 System / hygiene

| # | Control | Status | Evidence / note |
|---|---|---|---|
| 41 | `MainWidgetProvider.onUpdate` | working | settle + re-render |
| 42 | Signature permission `SEND_TICK` | working | good practice, kept |
| 43 | `allowBackup="true"` | broken | `AndroidManifest.xml` — state can leak into backups; export path will replace this with explicit backup rules |
| 44 | Keystore committed + password in `build.sh` | broken | `keystore/tracker.keystore`, `build.sh` (problem 15) — **kept out of scope** (see §11) |
| 45 | CI force-commits built APK to branch | broken | `.github/workflows/build.yml` — fixed in this overhaul (artifacts only) |
| 46 | Widget preview rows' empty handler (= #7) | — | — |
| 47 | Strings hard-coded in Java | broken (i18n) | every visible string is inline English; `strings.xml` has 6 keys only |
| 48 | Content descriptions | broken (a11y) | exactly one (`refresh_widget`); every in-app control is unlabelled (problem 9) |
| 49 | Theme: dark-only, `Theme.Material.NoActionBar` | broken | `values/styles.xml`; no light/AMOLED; wrong contrast on 9-11 sp text |
| 50 | Text sizes 9–11 sp | broken | problem 9 — below sane minimums at font scale 2.0 |

### 4.8 Summary

- **broken**: #2, #28, #33, #43, #44, #45, #47, #48, #49, #50 (10)
- **no-op**: #7 (1)
- **cosmetic**: #3, #5, #12, #16, #20, #31, #39, #40 (8)
- **missing**: #22, #25, #26 (3)
- **working**: #1, #4, #6, #8, #9, #10, #11, #13, #14, #15, #17, #18, #19, #21, #23, #24, #27, #29, #30, #32, #34, #35, #36, #37, #38, #41, #42 (27)

Every row above has an owner in the phases below; the target end state is **0 broken / 0 no-op / 0 missing**.

## 5. Segment log design note (Phase 0 deliverable)

**Goal.** The app is called *Timeline* but knows only per-day totals. We add a persisted segment
log — `(activityId, startMs, endMs, kind)` — as the source of truth for recorded days. Daily
totals, the 24 h ring/linear timeline and insights all derive from it.

**Where it lives.** `core/Segments.java` (new, Android-free):

```java
final class Segment {
  String activityId;   // null = untracked / User Left period
  long startMs, endMs; // [startMs, endMs)
  int kind;            // KIND_TRACKED=0 (counted toward budgets), KIND_BOOT=1 (reboot downtime)
}
```

`Data.history` entries gain `segments` (only for records written after this change). The live
`State` owns the *today* segment list which is finalized into the `DailyRecord` at day close and
then sliced for the timeline view.

**Recording points** (all inside `RoutineEngine`, no Android deps):

- `charge()` appends/grows a TRACKING segment for the currently active task for every elapsed
  millisecond it accounts for (the function is the single place all time flows through).
  `boot=true` segments are recorded with `kind=KIND_BOOT` and settle against the fallback
  activity exactly as today (reboot-downtime rule).
- `select()` closes the open segment at the switch instant; `finishTask`/`endOnOther` close it too.
- `settle()` closes the open segment when rolling over a midnight boundary and starts the new
  day's list (today's in-flight days keep their list; `updateTodayRecord` mirrors it into the
  record).

**Size bound.** Segments are merged when adjacent (same id & kind) so the list stays tiny
(≤ #switches + 1 per day). No periodic compaction needed. Stored inside the versioned JSON
payload, so retention (30/90/365 days/forever, new setting) governs their lifetime together
with totals; exporting JSON backups includes them.

**Partial first day (fresh install mid-day).** A new install now starts tracking immediately at
install time. The elapsed portion of the local day *before first launch has no data and is
fiction to invent*. The least invasive option — adopted — is to charge the elapsed part of the
partial first day to the **fallback activity** (`other` by default), exactly the existing
reboot-downtime rule, without breaking engine invariants: `startDay()` runs for the current day,
then `charge(elapsedSinceDayStart, boot=true)` accounts for the untracked morning. The segment is
stored with `kind=KIND_BOOT` and is rendered as such (hatched) in the timeline. Existing
behaviour for already-installed apps is untouched. Documented for users in README.

**Strict mode (existing installs).** Unchanged semantics in every respect; the segment log is
purely additive observability. `USER_LEFT` gaps are recorded as `activityId=null` segments so a
day can be audited honestly; no budget behaviour changes.

**Flexible log mode** (new installs, recommended): budgets are optional targets; exceeding a
target never forces a switch, and `USER_LEFT` cannot occur (see §6). Time always lands on the
active activity; segments capture it the same way.

**Days recorded before the upgrade** have totals only, no segment timestamps. The UI labels
them “Totals only — recorded before v1.4” and shows totals without a fake timeline. `DailyRecord`
gains `boolean segmentsLost` for records loaded from schema ≤ 2 payloads.

**Migration.** Schema 2 → 3 adds `segments` to state/history and `settings` to root. v1 (legacy
fixed-index prefs) is migrated by the existing `migrateLegacy` path, then the v1→v2→v3 chain —
all through the new migration framework with fixtures (§6).

## 6. Engine behaviour changes (the exhaustive list; everything else is additive)

Existing assertions are the specification for Strict mode. The following changes are made, each
with new tests, and each listed here as required by the brief:

1. **Fresh install starts tracking immediately** (product decision). `freshInstall()` schedules
   the current local day immediately and charges `now − dayStart` to the fallback activity via
   the reboot-downtime rule (§5). Tests that asserted `WAITING` after fresh `freshData()` are
   updated to the new contract (`TRACKING`, fallback active, charged from day start). No other
   Strict-mode assertion changes. `restoreDefaults()` (customize flow) is unchanged: it keeps
   the day running.
2. **Configurable day start** (`dayStartMinutes`, default 0 = local midnight). All day
   boundaries (`startOfToday`/`nextMidnight`) honour it; a day that starts at 21:00 runs
   21:00→21:00 local. Mid-day boots charge from the configured boundary, never before it.
3. **Configurable roles**: `firstTaskId` (replaces hardwired `SLEEP_ID` lookup in `startDay`) and
   `fallbackTaskId` (replaces hardwired `OTHER_ID` for budget exhaustion, reboot downtime and
   recovery donors). Both default to the existing values (`sleep` / `other`), are user-editable
   in Settings, and fall back to schedule order if the configured task was archived/deleted.
4. **DST-correct day length**: day boundaries come from the local wall clock (Calendar fields),
   so spring-forward days are 23 h and fall-back days 25 h; budgets stay at 1,440 tracked minutes
   and settlement is always by elapsed milliseconds, never by wall-clock subtraction. New tests
   pin NY/London 23 h/25 h days, and a midnight-crossing during a DST transition.
5. **Day mode** (`settings.dayMode`): `STRICT` (default for upgrades) = today’s semantics,
   including `USER_LEFT`. `FLEXIBLE` (onboarding default for new installs): budget exhaustion
   never forces a switch and `USER_LEFT` cannot occur; the active task just runs over its target;
   split breaks work the same but never hard-lock. Strict-mode paths and their tests untouched.
6. **Segment recording** (§5): purely additive; no Strict-mode assertion changes.
7. **`DAY_MINUTES` unchanged** (1440). “DST-correct” is about boundaries and settlement, not
   about silently shrinking budgets; the 23/25 h wall-clock days are surfaced in tests and docs.
8. **Task “archive”** instead of delete-only semantics: archived activities vanish from Today and
   budgets but keep identity/history; engine treats archived tasks like delete with their
   allocation retired to the recipient (`deleteTask`) — UI/engine flag only.
9. **Fresh-install 2-minute midnight window removed** — superseded by (1).

## 7. Design system & UI implementation plan (Phase 2+, hand-rolled Material 3)

- **Palette**: fixed M3 tonal scheme (fallback, APK-brand colours: primary #D9C58A-ish amber on
  warm dark, success/danger/tertiary) + **dynamic colour** from the wallpaper on API 31+ via
  `android.R.color.system_accent1..4`/`system_neutral1..2` roles (no library needed), AMOLED
  variant (true-black surfaces) and light variant. Scheme selected in Settings (System/Light/
  Dark/AMOLED; dynamic on/off), applied by recreating the activity with a
  `ContextThemeWrapper`-equivalent colour map (all colours flow through one `Palette` class).
- **Edge-to-edge**: `WindowCompat`-free manual inset handling (`setDecorFitsSystemWindows(false)`
  API 30+, `fitSystemWindows` fallback ≤ 29), status/nav bar icon contrast per palette.
- **Predictive back**: `android:enableOnBackInvokedCallback=true` (API 33+); finish() on back.
- **Adaptive**: ≥ 600 dp width (or landscape) shows Today list + detail (two-pane) instead of
  navigation; else single pane with bottom nav. All sizes from dp; text always sp; every touch
  target ≥ 48 dp (row heights fixed ≥ 56 dp, icon buttons padded to ≥ 48 dp).
- **Type/contrast**: body ≥ 14 sp; labels ≥ 12 sp; ratios ≥ 4.5:1 on both themes (checked in
  palette constants). **TalkBack**: `contentDescription` on every control (widget already has one);
  row roles set (`AccessibilityNodeInfoCompat`-free: `isClickable`, `setContentDescription`).
- **RTL**: `supportsRtl="true"` already; layout directions audited — all new layouts use
  `start/end`, never `left/right`.
- **Strings**: all user-visible text moved to `res/values/strings.xml` (+ pseudo-locale check
  with `en-XA`/`ar-XB` noted as manual CI step).
- **Monochrome launcher icon** added (`mipmap-anydpi-v26` with `<monochrome>`), plus a themed
  adaptive foreground refined (existing artwork kept).
- **Typography**: `sans-serif` (system) at M3-ish sizes; headline 22/28, title 16/24, body 14/20,
  label 12/16 — mapped in `styles.xml` (DayNight-independent; colours from `Palette`).

## 8. Persistence & migration redesign (Phase 1 deliverable)

Problems addressed: silent total-data-loss on double-decode failure (problem 10), whole-file
`commit()` on every sync incl. receivers, no migration framework, no export/import.

Design (`core/Migrations.java`, `core/StateStore.java` — Android-free logic + thin Android shell):

1. **Migration framework**: ordered, versioned migrations `Migration { fromSchema, toSchema, migrate(Json-ish) }`.
   `RoutineCodec.decode` reads `schema` (absent ⇒ 1) and folds through every step to current.
   Codec v3 writes `schema:3`. **Fixtures**: `tools/fixtures/legacy-v1.2-prefs.xml` (real legacy
   fixed-index payload), `schema2-full.json` (exported current payload), `corrupt-primary.json`
   (truncated mid-object), `corrupt-both.json`. Tests assert: legacy→current lossless,
   schema2→current lossless, corrupt payload ⇒ recovery path, never a wipe.
2. **Atomic write**: encode → write to `<prefs>.tmp` via a dedicated prefs file → fsync where
   available → swap into both mirrors with monotonic `savedAt` (as today, tie-broken by file
   index), then **prune rolling backups**: the two newest *decodable* payloads are kept as
   `tracker_state.backup.1/2` (delete-then-write to bound wear).
3. **Quarantine, never wipe**: if **neither** primary nor mirror decodes (and no backup does),
   the bad payloads are **copied, not overwritten**, into `files/quarantine/` with a timestamp +
   reason, and a `diagnostics.prefs` flag `recovery_offer=1` is set. The app then starts fresh
   **but tells the user** (today-tab banner + Settings entry "Restore from backup") instead of
   silently discarding their data (fixes problem 10 exactly).
4. **Off main thread**: all `SharedPreferences` access moves to a worker (`Tracker` methods gain
   async variants used by receivers; `goAsync()` in `SystemEventsReceiver`/`TickReceiver`/
   `TapReceiver`; UI thread never reads prefs — it reads the in-memory `Data` refreshed by sync).
   `commit()` only from the writer; readers use `apply()`-free snapshots.
5. **Export/import**: JSON backup (same schema-3 document) via `ACTION_CREATE_DOCUMENT` /
   `ACTION_OPEN_DOCUMENT`; CSV export (segments + daily totals) for spreadsheets; import
   performs a full decode + migration validation, shows a summary and requires confirmation —
   round-trip tested in JVM tests.
6. **History retention** setting (30/90/365/forever, default 90) trims `history` (and segments)
   inside `updateTodayRecord`.

## 9. Widget & alarm redesign (Phase 1/5)

- **Pure model** `core/WidgetHeaderModel.java` decides, from `(phase, activeName, remainingMs,
  nextMidnight, now)`, the header status text, status color role, countdown visibility + deadline,
  banner kind + text. `WidgetRenderer` becomes a dumb binder. **Regression test:** TRACKING shows
  `"<Active> •"` with countdown **visible** (the exact failure being fixed, problem 1).
- **List widget**: rows built from user data — circular icon bubbles via `setBackgroundColor`
  (rounded drawable + dynamic color), white monochrome glyph per icon family (existing five
  vector glyphs kept; every new colour/icon combination works without pre-baked drawables),
  dynamic pill/background tints, progress bars tinted via `RemoteViews.setColorStateList`
  (“setProgressTintList”, API 21+). Minimum size 4×2 (`widget_info.xml` `targetCellHeight=2`,
  `minResizeHeight` 110 dp); rows scroll; 5 pre-baked `bar_*`/`pill_*`/`icbg*` XMLs retired.
- **Compact "Now" widget**: new provider: activity name, countdown Chronometer, one-tap
  "Next" button (switch to next unfinished activity) — layout `widget_now.xml`.
- **Alarms**: one alarm at the **next real boundary** (next split-part/task transition or day
  boundary, whichever first), plus an inexact **30-minute safety refresh** (`setAndAllowWhileIdle`)
  instead of every-minute wake-ups. Battery cost drops from ≤1440 wake-ups/day to ≤48. The
  Chronometer keeps rendering seconds itself; documented trade-off in README (Doze may defer the
  *rows* refresh; the visible countdown stays honest because it counts down to an absolute
  timestamp).
- **Broadcasts**: manifest keeps `RECEIVE_BOOT_COMPLETED` + `TIMEZONE_CHANGED` (system broadcasts
  allowed to manifest receivers on API 26+). `ACTION_SHUTDOWN`/`TIME_SET`/`TIME_CHANGED`/
  `DATE_CHANGED` are removed from the manifest and handled by: (a) the boundary alarm itself,
  (b) a **runtime-registered** receiver inside the app process (TIME_SET/TIME_CHANGED/
  DATE_CHANGED/TIMEZONE_CHANGED) whenever the Activity exists, and (c) timestamp-based settlement
  on every resume/widget render. Rationale: on API 26+ those implicit broadcasts are not
  delivered to manifest receivers, so today’s declarations are dead weight (problem 10, verified
  against the platform broadcast allowlist behaviour).
- `updatePeriodMillis` 30 min → `0` (we drive updates with boundaries + safety refresh).

## 10. Security & hygiene decisions

- **Signing keystore**: untouched, never printed, never copied. in-place upgrades must keep the
  same certificate; rotating it is out of scope (changing it breaks upgrades — stop-and-ask
  trigger respected; brief keeps keystore as-is).
- **`build.sh`**: remove the hard modelcoded *default* `-storepass/-keypass` values only by
  introducing env override `TRACKER_STOREPASS`/`TRACKER_KEYPASS` that **fall back** to the
  existing passwords so CI keeps signing with the same identity; the password is not printed.
  (Removing it outright would break the CI signing step; rotating it is forbidden.)
- **`allowBackup="false"`**, plus explicit `dataExtractionRules`/`fullBackupContent` (app data
  excluded) — import/export are the supported backup path.
- **CI**: drop the force-commit of `dist/` APK; upload as workflow **artifact** (7-day retention)
  instead; keep `run-tests.sh` gate; keep emulator job as-is (KVM only).
- **Permissions**: unchanged + optional `POST_NOTIFICATIONS` (runtime-requested, opt-in).
  `INTERNET` still forbidden; enforced by static check.
- `SEND_TICK` signature permission retained for the minute-tick compatibility path.

## 11. Phases, acceptance mapping and explicit cuts

- **Phase 0** (this document + `DEPENDENCIES.md` + baseline record) — DONE with caveats (§1).
- **Phase 1** — reliability: widget header model + regression test; migrations framework +
  fixtures; quarantine/backup/atomic persistence; segment log; configurable day start/roles;
  day mode (Strict/Flexible); DST 23/25 h tests; broadcast/alarm redesign; fresh install starts
  immediately. JVM tests are the gate. NOT signed off until `run-tests.sh` is green incl. new tests.
- **Phase 2** — design system in code + shell (tab bar → adaptive nav, palette, edge-to-edge,
  predictive back, strings extraction, a11y labels, monochrome icon, two-pane, 48 dp helpers).
  Stack decision executed as §3.
- **Phase 3** — Today (hero card, ring, haptics, Undo snackbar, real first-run state), Customize
  (bottom-sheet/full-screen editor, searchable icon picker ≥48 bundled vector glyphs, ≥16+custom
  hex colour swatches, time stepper 5-min snap, drag reorder, budget bar, archive, split editor,
  presets save/rename/duplicate/delete, template gallery of 8 24 h-exact presets), onboarding
  (immediate start + mode choice + battery flow keep), Settings (all controls functional).
- **Phase 4 (P1)** — Timeline (ring + linear, tap segment, edit/split/delete/back-fill with
  overlap validation), Insights (day/week/month/custom range, averages, plan vs actual, streak).
- **Phase 5 (P1/P2)** — widgets rebuilt (P1); notifications + `Now tracking` ongoing notification,
  QS tile, launcher shortcuts (top-4 activities), export/import + CSV, per-app language
  (P2); Quick Settings tile; haptics wiring.
- **Phase 6 (P0 hardening)** — a11y pass, font scale, pseudo-locale strings, `shrinkResources`,
  lint in CI, release build, README/RELEASE_NOTES rewrite, final report.

**Explicit cut rule**: anything not finished is listed in “Known limits” with the reason. Reliability
work and tests are never cut. If context/time runs short: cut P2 (notifications, tile, shortcuts,
export) before P1 (Timeline/insights/widgets); P0 phases are never cut.

## 12. Ideas (not built — captured per brief)

- Glance/Kotlin/Compose migration (needs network access to Google Maven + emulator; see §3).
- Wear OS companion; home-screen shortcut pinning; widget configuration activity (template/reorder).
- Weekly PDF/CSV report emailed via share intent; per-activity goals and streaks UI; widget
  tap-to-open deep links; foldable posture handling; per-app language via `AppCompatDelegate`
  (needs AndroidX — rejected for zero-dependency build).
- Archived activity browser; CSV import; “focus session” DND integration (needs DnD permission).

## 13. Regression guardrails

- `run-tests.sh` must stay green (existing assertions untouched except §6 items, which are listed
  above). New tests: `WidgetHeaderModelTest`, `MigrationsTest`, `SegmentsTest`, `DstTest`,
  `StateStoreTest`, plus extensions to `RoutineEngineTest`-style coverage for day mode/day start/roles.
- No `INTERNET`, ever; enforced by `ci/apk-static-checks.sh`.
- Strict mode semantics: unchanged unless listed in §6.
