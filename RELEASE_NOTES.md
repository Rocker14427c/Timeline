# 24H Activity Tracker v1.4.0

## The release that was audited on a device before it shipped

versionCode 7 · minSdk 26 · targetSdk 34 · no `INTERNET` permission

v1.3.51 was repaired from a bug report. It had never been inflated on a device, so its first screen
crashed and nothing in the toolchain noticed; the fixes that followed were reasoning about code rather
than looking at a screen. This release closes that gap first and fixes what it found second.

Every screen is now captured on an emulator in four configurations — 411x914 and 360x640 and 320x568,
dark and light, font scale 1.0 and 2.0 — and each capture is checked by rules that read the rendered
view tree rather than the source: nothing clickable off the display, nothing under a system bar, every
control at least 48dp in both axes, nothing collapsed to zero area, and nothing clipped away where no
gesture can reach it. The last run reports **0 violations across 57 dumps**, with no capture failures.
The same rules, run over the shipped v1.3.51 source, report **8 errors**, and the colour check reports
**16 failing pairings** there against **0** here. A rule that stops describing the bug cannot be quietly
loosened, because CI requires it to keep failing on the old tree.

### Fixed

- **The first-run tour could not be finished on a small phone at a large font.** It was built inside the
  activity's own layout with no scrolling at all — the shipped `Onboarding.java` contains no `ScrollView`
  — so at 320x568dp with font scale 2.0 a page was taller than the screen and clipped its own buttons.
  It is now an overlay window whose page scrolls and whose buttons are pinned below it, and it has a
  fifth page that asks for the two optional permissions instead of surprising the user with them later.
  All five pages dump clean in all four configurations.

- **Settings rows squeezed their titles and lied about being tappable.** A row passed its explanation
  into the trailing slot rather than under the title, so the title was left a sliver; the Language row
  had no action at all and did nothing when tapped; the About row looked tappable and was not. Prose now
  goes under the title, every row does something, and Language really changes the language.

- **A row's own chevron was pushed off the display at 320dp.** A horizontal LinearLayout measures a
  weighted child last, out of whatever is left after the others have taken what they asked for, so a
  value like "System default" at font scale 2.0 took the whole row: the title got nothing and the
  trailing chevron landed at x=660 of a 640px display, clipped away by a parent that cannot scroll. The
  row lost its value and the affordance that says it can be tapped, at the same moment. The trailing
  column is now capped to a share of the display and ellipsised, in the component that owns the row's
  width budget, so every row gets it.

- **The first day started at midnight, not at install.** A new install sat in `WAITING` until the next
  day boundary, so someone who installed at noon had a tracker that did nothing for twelve hours.
  `RoutineEngine.beginFirstDay` now starts the first day at the moment of installation, with the full
  1,440-minute budget rather than what is left of the calendar day, and that first day ends at the next
  boundary. Verified on a device: seconds after a mid-day install the state is `phase = 1`,
  `active = sleep`, `minutes = 1440` and `c:sleep` a few thousand milliseconds, then a clean rollover at
  midnight.

- **Controls smaller than a thumb.** The device gate found ten violations in one run — a 36x48dp drag
  handle, 40x48dp move buttons, 44x48dp row overflow — and fourteen more in a later one: the choice
  chips in the new-task and edit-task sheets measured 54x40dp and 44x40dp, and those chips are the only
  way to pick a task template, a duration, a day boundary or a recovery donor. Every control is now at
  least 48dp in both axes. The static rule that should have caught the chips first only inspected
  builders with "utton" in the method name, so `choiceChip` was never looked at; it now covers any
  builder that makes its view clickable, in both axes.

- **Nothing respected the navigation bar.** The snackbar used a fixed 76dp bottom margin, which only
  happened to work with a gesture bar; with three navigation buttons it sat under the bar, where the
  system owns the touch, and its Undo action could not be tapped. It now clears the real inset. A sheet
  is its own window, so it asks its own window for that inset rather than the activity's, and caps its
  body by the chrome actually present instead of a flat fraction of the display — which is what makes a
  sheet fit at 568dp with font scale 2.0.

- **Sixteen colour pairings were below the WCAG minimum, and nothing had ever measured them.** Muted
  text at 3.26:1, outlines at 1.3:1, light-theme positive text at 2.56:1, and an ink-selection rule that
  picked by perceived luminance and chose the *weaker* of black and white for five of the sixteen
  accents, including coral and emerald. `Palette.onColor` now picks whichever ink measures better
  against the accent, which cannot fall below 4.58:1 because the two ratios against one colour multiply
  to 21. The light theme needed three new tokens, since the v1.2 task identity colours are a contract
  and were not touched. All 68 pairings across three themes and sixteen accents now pass, worst 3.10:1
  against a 3.0 minimum for a non-text component.

- **A rotation destroyed whatever was being typed.** The manifest declared no orientation, nothing
  handled a configuration change, and there were no landscape resources, so the app rotated freely into
  a layout that had never been made. Rotation recreates the activity; a sheet is a dialog window and
  dies with it, taking the draft with it — and every form in this app is a sheet. The tour also
  restarted at page one. The orientation is now locked to portrait, with the reasoning in the manifest,
  and a static rule keeps the decision from being undone silently.

- **The Customize row over-subscribed its own width at 320dp.** Six controls in a 320dp row left the
  task name no room; it is four now, at 134dp of fixed width, and reordering no longer depends on a drag
  gesture — the row's action sheet offers Move up and Move down. Confirmed clean on a device at
  320x568dp with font scale 2.0.

### Added

- **Language** — System, English or हिन्दी, applied at the context level so the whole app follows it,
  with the Hindi catalogue kept in lockstep with the English one (616 resources, checked on every push).
- **A fifth tour page** for the two optional permissions, with their state reported honestly.
- **Move up / Move down** in a task row's action sheet, so ordering does not require a drag.
- **An on-device layout audit**: long-press the version row in Settings and the screen you are looking at
  is checked against the same four rules CI runs, in your real configuration. Undocumented on purpose,
  no permission and no network — it only reads views already on screen.
- **Widget pinning** from inside the app, where the platform supports it.

### Verification

What runs on every push, and what it produced for this release:

| Check | Result |
|---|---|
| `tools/check-api.py` — every framework symbol exists, no double attach | 46 files, 71 project types, clean |
| `tools/check-ui-refs.py` — resources resolve, en/hi aligned | 616 resources, clean |
| `tools/check-ui-layout.py` — seven source rules, six errors and one warning | 0 errors here, 8 on the shipped tree |
| `tools/check-contrast.py` — WCAG 2.1 over the declared palette | 68 pairings pass, worst 3.10:1; 16 fail on the shipped palette |
| `tools/ui-gate.py --self-test` — six fixtures, two of them shipped bugs | pass |
| Engine tests (pure JVM) | 46 test methods, 496 assertions |
| `ci/apk-static-checks.sh` — aapt2 and apksigner over the signed artifact | 75 checks, 0 failures: the version agrees with the manifest, no `INTERNET`, every component registered, all 46 classes and the generated `BuildConfig` in the dex, signature valid |
| `ci/apk-static-checks.sh --self-test` — the checks themselves, needing no SDK | the good fixture passes all of them; a bad one is caught across all 10 mutations |
| Device lane: boot, launch gate, capture, layout gate, end-to-end | 57 dumps, 4 configurations, 0 violations, 0 capture failures |

The end-to-end script drives the engine on the device through a real day: a mid-day install that is
tracking immediately with the full 1,440-minute budget, the rollover at the boundary, a manual switch
that accrues from timestamps — a 70-second wall-clock advance has to charge the active task at least
60 seconds, and the committed log shows 71.7 s — a task exhausting its allocation and falling through to
Other, Other exhausting and locking the day as unresolved, a fresh day starting Sleep-first, and a real
`adb reboot` with the active task and its progress intact. It passes end to end, and it is now a blocking
step rather than an advisory one.

The launch gate installs the APK, walks all four destinations so every screen's `build()` runs, and
requires the activity in focus with its process still alive. It judges the device's crash buffer per
process rather than requiring it to be empty: one run failed on a `SIGILL` inside the emulator image's own
search box, which is not this app's defect, and because the capture and the layout gate run behind it, the
whole lane went red having verified nothing. Crashes in other processes are published as a warning and
left in the committed buffer, not swallowed.

The evidence is committed to the branch rather than left in job logs: `dist/ci-logs/linux/` carries the
capture log, the gate report, the end-to-end log, the boot and launch-gate logs, logcat and the crash
buffer, and `dist/ci-logs/linux/ui/` the per-configuration device metadata beside any screen that failed
to dump. Screenshots and hierarchy dumps are workflow artifacts. This matters more than it sounds — job
logs and artifacts live on hosts that a reviewer may not be able to reach, and two steps in this pipeline
were, until this release, reporting success while delivering nothing: one committed no evidence when a
concurrent run conflicted with it, and one hid a failing assertion behind `continue-on-error`, which is why
that step is no longer advisory. A third was found after this release was first published, and it was the
worst of the three: the static APK checks ended with `echo "static-checks exit: $?"`, whose own status is 0,
so a script that had been failing **66 assertions on every run it ever made** reported success. Sixty-one of
the 66 were checks that had found exactly what they were looking for - `set -o pipefail` turns
`echo "$DUMP" | grep -q PATTERN` into a failure whenever grep matches and exits early - and five were
patterns written from memory of what `aapt2` prints rather than from its output, including three that assert
a permission is *absent* and therefore passed on any artifact whatever. They pass now, a self-test proves on
every push that they can still fail, and the release job runs them before it publishes.

### Known gaps

Stated plainly, because an audit that claims more than it covers is worse than none:

- **No screen-reader testing.** Touch targets and content descriptions exist, which is the floor. Focus
  order, the per-second countdown's live region, and heading structure have never been exercised with
  TalkBack.
- **The widget and the Quick Settings tile are not audited on a device.** They are drawn outside the
  app's window, so this capture cannot see them. Their colours are checked statically; their geometry is
  not checked at all.
- **Contrast is measured against the palette the themes declare.** Anything tinted, blended or overlaid
  at runtime — a task colour at partial alpha over a card, a scrim, a chart line — is not covered.
- **Landscape is locked out, not laid out**, and a split-screen resize still recreates the activity, so
  it still discards an open sheet's draft. Fixing that properly means each sheet restoring its own
  fields, which is a refactor across every call site.
- **No human has looked at the screenshots.** The rules measure geometry. Whether a title is ellipsised
  to nothing, or a colour looks wrong in situ, is a question about pixels and it is still open.
- **The end-to-end script cannot verify that reboot downtime is charged to Other.** That needs a clock
  that moved forward while the device was down; an emulator's clock comes back at host time, so the gap
  runs backwards and the engine correctly charges nothing. The rule is verified where the clock can be
  controlled, in `RoutineEngineTest.timestampAndRebootSettlement`, and the script's comment says so.
- **One emulator, one host.** No physical device has run this build, and the macOS lane cannot virtualise
  on its runner, so it produces diagnostics rather than a verdict.

### Artifact

`24h-activity-tracker.apk` — versionCode 7, versionName 1.4.0, signed with the repository's debug-grade
release key, attached to this release and built by CI from this commit. Install with `adb install -r`, or
open the APK on the device; no `INTERNET` permission is requested, so nothing leaves the phone.

The APK is not committed to the repository. It used to be, force-added past a `.gitignore` that excludes
both `dist/` and `*.apk`, and the binary in the tree came in with the imported v1.3.51 baseline: it matched
neither that release's published asset nor anything this branch builds, at the path the README told a
reader to install from. `bash build.sh` writes the same path locally; the signed asset on the release is
the artifact of record, because a binary in a tree cannot say which build produced it.

A digest identifies one build, not one source state. Three CI builds of the same application source produced
three different sha256 values, because zip entry timestamps vary between runs, so a locally built APK will
not match the published one byte for byte and that is not a sign of tampering. Compare the `versionCode`, the
signature and the static-check report instead; the report is committed at `dist/ci-logs/linux/apk-checks.txt`
with the digest, the size and the version of the artifact it judged.

---

# 24H Activity Tracker v1.3.51

## Hotfix release: the 1.3.5 build crashed on launch

versionCode 6 · minSdk 26 · targetSdk 34 · no `INTERNET` permission

1.3.5 shipped a UI that had never been inflated on a device: no KVM-capable runner was available
for those builds, so the emulator smoke test was skipped and the first screen was never exercised.
It crashed immediately. This release fixes that crash, adds the static gate that catches its whole
bug class, and fixes two more defects the same audit turned up in the block around the crash.

### Fixed

- **Launch crash — `IllegalStateException: The specified child already has a parent`**
  (`TodayScreen.build` line 109 → `Screen.view` → `MainActivity.showTab` → `onCreate`).
  The "state recovered" note added its text view to the card and then to the row inside that card,
  so the second `addView` threw while Today was still being inflated — before anything reached the
  screen. The text is now added once, to the row.
- **`Screen.rebuild()` left stale view caches.** `rebuild()` detaches the tree and calls `build()`
  again, but TodayScreen's `rows`/`builtSignature`, CustomizeScreen's
  `builtTasks`/`builtPresets`/`templatesBuilt` and HistoryScreen's `dayRows`/`builtDays` survived
  it, so a rebuild would have repainted detached views and left the new containers empty. Each
  `build()` now clears its own caches first. Latent rather than live: nothing calls
  `Host.rebuild()` yet.
- **The "state recovered" note could not be dismissed.** `Tracker.mirrorRescue` is a static latch
  set once per process when the mirror store rescues an unreadable primary store, and
  `MainActivity.refresh()` re-read it and re-wrote `Prefs.setStateRecovered(true)` on *every*
  refresh. Dismissing the note cleared the preference, and the next refresh — a minute tick, a
  task switch, any edit — put it straight back, so the close button appeared to do nothing.
  `Tracker.consumeMirrorRescue()` now reads and clears the latch, so the note is announced once per
  rescue as its own comment promises, and the persisted preference owns the dismissal.

### Audited, no defect found

The same pass covered the other paths that never ran on a device: every `addView`/`add` pairing in
all 44 sources; every cast (each guarded by `instanceof`); every `find()` and list `get()` result
(null- or emptiness-guarded); the split-part and permille arithmetic (no division by zero —
`Math.round` of `NaN`/`Infinity` is clamped to 0…1000); `DragReorder`, whose indices all come from
`indexOfChild` and are guarded against `-1`; the picker option/action lists, kept in lockstep so
no index can skew — the colour grid is sized from `Palette.SWATCHES.length` (17) and labelled from
`swatch_names` (17 items in en and hi), the glyph grid from `Icons.taskCount()` (30) and
`icon_names` (30 items in both), with `MAX_ICON` = 29, and both label lookups bounds-guarded so a
skew could not index out of range;
the backup import path (`BackupCodec.read(null)` and `Backup.read` failure both return null and
`confirmImport` reports `import_failed` instead of dereferencing); and `ThemeManager.edgeToEdge`
against minSdk 26.

### New static gate

`tools/check-api.py` now models view attachment. Within each method body it tracks which variables
are currently attached to a parent, treats `removeView`, `removeAllViews` and reassignment as
detachment, and reports a second attach of the same variable. Run against the pre-fix
`TodayScreen.java` it reproduces the reported crash exactly —
`TodayScreen.java:109: noteText is added to a second parent (first added at line 98)` — and
against the fixed tree, the loop-and-rebuild pattern, remove-then-re-add, and the `add(root, view)`
screen helper, it reports nothing.

### Verification

What ran for this release:

- `run-tests.sh` — the 27 pure-JVM engine suites, unchanged and unweakened.
- `tools/check-api.py` — all 44 sources, now including the view-attachment model.
- `tools/check-ui-refs.py` — 591 resources, every reference resolves, en and hi catalogues aligned.
- `ci/apk-static-checks.sh` — aapt2 and apksigner verification of the signed APK.
- The build and the JVM suites on both `ubuntu-latest` and an Apple-silicon macOS runner, so
  `build.sh` is now known to be portable; the macOS lane only needed GNU coreutils on PATH for
  `sort -V`, `date -d` and `timeout`.

What still could not run:

- **The app has not been booted on an emulator for this release either.** The ubuntu lane gates its
  emulator phase on `/dev/kvm`, which GitHub's Linux runners do not expose. This release added an
  Apple-silicon lane on the expectation that macOS virtualises through Hypervisor.framework instead,
  and measured the runner: `kern.hv_vmm_present: 1` with `kern.hv_support: 0` — the runner is itself
  a VM and nested virtualisation is not exposed, so the emulator process dies during startup (API 34
  arm64, under both `-gpu swiftshader_indirect` and `-gpu host`). Unaccelerated software emulation
  does not fit a CI budget. `avdmanager` is a second, separate blocker on JDK 17: it still parses XML
  through JAXB, removed from the JDK in 11, so the lane writes the AVD's `.ini` and `config.ini`
  directly when `avdmanager` cannot.
  The lane now probes for virtualisation first, reports the reason as a workflow notice and skips
  cleanly, and runs the whole sequence — boot, launch gate, `ci/emulator-script.sh` — unchanged on
  any self-hosted runner that can virtualise. Its launch gate installs the APK, starts
  `MainActivity`, walks all four tabs so every `build()` executes, then requires an empty crash
  buffer and an activity that holds focus. That is precisely the assertion 1.3.5 needed.
- So the crash fix rests on reproducing the reported stack trace statically rather than on a device
  run: the new gate reports the pre-fix source at the reported line and is silent on the fixed one.
  Treat that as strong evidence, not as a substitute for installing the APK.

### Artifact

`24h-activity-tracker.apk` — 279,673 bytes,
`sha256:c9894d7ad12d8a2e6a8c6b0a274393f4532fe4c6c15db56689c80674bbb7d8ed`, signed with
`keystore/tracker.keystore` (alias `tracker`) under APK Signature Scheme v1 plus v2/v3. Built by the
`release` job of run `46566462706` from commit `4be28d0`, the commit tag `v1.3.51` points at.

Builds are not byte-reproducible — zip entry timestamps differ between runs — so the copy committed
under `dist/` is a different build of the same source and its digest will not match. The digest above
is the attached asset's and is the one to verify against. Installing over 1.3.5 is an in-place
upgrade (versionCode 5 → 6, same package name and signing key), so existing data is kept.
1.3.5's release page now carries a banner pointing here.

Everything else is unchanged from 1.3.5, carried over below.

---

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
