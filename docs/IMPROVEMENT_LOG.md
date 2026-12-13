# Improvement log

What changed, in the order it changed, and what forced each change. Commits are on
`arena/1d326208-timeline`; the branch started from `Stable` at `e8fb9ae` and imported the shipped,
bug-reported build from `Usable-many-bugs-v1.3.51` (`6c17845`) as the thing to improve on.

The recurring lesson, which is why the order below is not the order anyone would plan: **a defect that cannot
be measured gets fixed once and comes back.** Most of this log is either a fix, or the discovery that the fix
could not be verified and the work needed to make it verifiable.

## Making the defects measurable

Before any interface work, the checks. Nothing here needs a device, so they run in the `build` job on every
push.

- `tools/check-ui-layout.py` (`4dc65c1`) — six source rules: `overlay-in-shell`, `overlay-must-scroll`,
  `row-summary-misplaced`, `trailing-prose`, `small-touch-target`, `row-summary-long`.
- `tools/check-api.py`, `tools/check-ui-refs.py` — cross-file symbol existence, and every `R.*` reference
  resolving with the English and Hindi catalogues aligned. These are the only compile-adjacent feedback
  available without a Java compiler in the working environment.
- `tools/ui-gate.py`, `tools/ui-find.py`, `ci/ui-capture.sh`, `ci/launch-gate.sh` (`1639ef1`, `e87939e`) —
  four device rules over hierarchy dumps, a way to tap a node by its label, and a launch gate that proves the
  activity holds focus without crashing.
- The rules are run against the shipped v1.3.51 tree as well as the current one (`--against`), and pass only
  if the old tree has errors and the new one has none. **6 errors and 3 warnings** in the shipped build, **0
  and 0** now. Without that comparison a rule can be loosened until it flags nothing and still report success.

`check-ui-layout.py`'s baseline output is the audit's list of what actually shipped:

`overlay-in-shell MainActivity.java:417` · `overlay-must-scroll Onboarding.java:1` ·
`row-summary-misplaced SettingsScreen.java:317` · `small-touch-target Widgets.java:89,102,115` ·
three summaries of 128, 141 and 144 characters.

## The fixes

**B1 — the first-run tour was unusable (`47b7028`).** The overlay was added to the shell as a third child of
its vertical `LinearLayout`, so it was laid out *below* the tab bar and its buttons fell off the display: at
320x568dp with the font scale at 2.0 there was no way past it, and no way to use the app. `Onboarding` is now
a `FrameLayout` added to a new `root` content view above the shell, with its own insets, page content that
scrolls and buttons pinned below it. Back steps a page; on the first page it leaves without marking the tour
seen. The shell ignores descendant focus while the tour is up. Same commit: 48dp minimums on the three button
builders, `switchRow` makes the whole row the target instead of a 44dp switch on a 56dp row, and the gate
gained a backdrop exemption so a correct modal overlay is not flagged.

**B2 and B5 — settings rows and the rows that lied (`c4a0ee1`).** Prose moved into the weighted summary slot;
the trailing slot now holds only a short value and a chevron, which is what stopped the title column being
squeezed to a sliver. The tile-hint and version rows are no longer clickable, because a row that looks
tappable and does nothing is worse than a label. The **Language** row became real: `ui/Lang.java`,
`Prefs.language`, `attachBaseContext`, `recreate()`, with `Tracker` wrapping contexts for the notification
observer and the widget renderer. The notification row routes to `ACTION_APP_NOTIFICATION_SETTINGS` rather
than re-asking for `POST_NOTIFICATIONS`, which after a first denial does nothing at all. Feedback folded into
Appearance, leaving six groups.

**B4 — the first day started at midnight, not at install (`7aa3f36`, verified green in `49011629235`).**
`RoutineEngine.beginFirstDay(Data, long now, long elapsed, TimeZone)` gives a fresh install a day that starts
when the app was installed and ends at the coming boundary, keeps the 1,440-minute budget and the Sleep-first
order, and charges the hours already elapsed to nothing. It refuses every state that is not a fresh install -
a running day, existing history, retired minutes, presets, or anything already consumed - and `Tracker` only
calls it when both legacy migrations returned null. 33 assertions cover it, including each refusal.

**B3 — anything anchored to the window bottom (`6ea2abb`, `06bfe44`).** The app is edge to edge, so the
content view reaches the display bottom and a hard-coded margin is a guess about the user's navigation bar.
`ThemeManager.barInsets` / `navigationInset` read the real insets; the snackbar's bottom margin was a
hard-coded 76dp that only cleared a gesture bar, and with three buttons the Undo action sat where the system
owns the touch. The bottom sheet had the same defect and worse: its root had no clearance at all, so its
action buttons - the ones that commit the form - were under the bar. It now pads by the dialog's *own* inset,
read after the dialog is shown, because a dialog is a separate window and is not necessarily laid out like the
activity that opened it. Its body cap was a flat 0.72 of the display, which ignored the sheet's own chrome and
ran the whole sheet off the display at 568dp with the font scale at 2.0; chrome is now estimated at the same
font scale the text is drawn at.

**The touch targets (`41f6c91`).** Ten device findings, all on Customize: `ImageView`s 36, 40 and 44dp wide.
`Widgets.iconButton` already asked for a 48dp minimum, but every call site overrode it with an explicit
`LayoutParams`, and an exact measure spec wins over `setMinimumWidth`. All eight sites are 48dp now. Widening
alone was not enough - the task row carried six controls, which left the task's own name about 58dp at 320dp
wide - so Move up and Move down moved into the overflow sheet the row already had. Both reorder paths survive:
the handle for a thumb, the sheet for a screen reader. The direction that cannot apply is left out rather than
shown disabled.

**A rotation destroyed whatever was being typed.** The manifest declared no `screenOrientation`, nothing
implemented `onConfigurationChanged`, and there were no `-land` resources - so the app rotated freely into a
landscape that had never been laid out, and the rotation recreated the activity. A `Sheet` is a dialog window:
it dies with the activity, and every form in this app is a sheet, so turning over in bed or putting the phone
in a mount discarded the task name being typed. The tour also restarted at page one, because its page counter
lives in the view rather than in saved state. The orientation is now locked to portrait and the reasoning is
in the manifest comment; `check-ui-layout.py` has an `orientation-settled` rule that errors unless the
manifest declares an orientation, something handles a configuration change, or `-land` resources exist, so the
decision cannot be quietly undone. The shipped tree fails it. A split-screen resize still recreates the
activity and still loses an open sheet's draft - that needs per-sheet state restoration and is recorded as a
known gap instead of attempted without a local compiler.

**A tap was landing on the part of a row that was not there.** `picker-accent` came back from the
320x568 font-scale-2.0 configuration as a 13,736-byte dump - the same size as `history` in the same
configuration, four captures earlier, because it *was* the History screen. The search for "Accent colour"
found the row scrolled halfway out of its viewport and returned the centre of the node's own bounds, which
for a half-scrolled row is not on the row: it was over the bottom navigation, so the tap changed tabs. The
three settings rows searched after it were then looked for on a screen that does not have them and reported
as "not tappable". The dump has carried two rectangles per node since the clipping fix and the gate had been
taught the difference; `tools/ui-find.py` had not. It now taps the centre of the visible part, and a match
with none of it on screen yields no coordinate at all rather than a point that lands on whatever is drawn
over the node.

The check that should have caught it compared each capture only with the one immediately before it. It now
compares against every tree captured in that configuration and names the twin.

**A settings row pushed its own chevron off the display.** The first run of the direction-aware walk found
one violation: an 18dp chevron at x=660 of a 640px display, in the 320x568 font-scale-2.0 configuration. A
horizontal LinearLayout measures a weighted child last, out of what is left after the others have taken
what they asked for, so a value like "System default" at font scale 2.0 took the whole row: the title got
nothing and the chevron at the end of the trailing column landed past the display, clipped by a parent that
cannot scroll. The row lost its value and the affordance that says it can be tapped at the same moment.
`Widgets.settingRow` now caps the trailing column to a share of the display and ellipsises it, which is
where the row's width budget is owned, so every row gets it rather than the one that was caught.

**The end-to-end script asserted the behaviour that was fixed months of commits ago.** It is advisory, and
`continue-on-error` reports success whether the script passes or fails, so it had "passed" three times while
failing on its first assertion: `phase expected '0' got '1'`. The app was right - `RoutineEngine.beginFirstDay`
starts the first day at install, which is the whole point of the change - and the script still encoded the
shipped behaviour, where a new install waited for midnight. Corrected, it now proves on a device that a
mid-day install is tracking immediately with the full 1,440-minute budget, and that the day rolls over
cleanly at the boundary. Its output is committed to `dist/ci-logs/linux/e2e.txt`, because a result nobody can
read is a result nobody has.

Two more defects in the same script, found only because its log became readable: it parsed the hierarchy
inline and accepted a task label only inside a band between 55% of the display and 150px from the bottom, so
a card above the band was reported missing from a screen showing it, and it swiped from 220px above the
bottom edge, which is the navigation bar, so the gesture changed tabs. It now uses `tools/ui-find.py`. And
`dev_set_epoch` formatted the device clock without seconds, so every jump landed on the start of a minute
and "jump forward 70 seconds" moved the clock by 11 to 70 depending on when it was issued - the accrual
assertion wanted at least 60 seconds of charged time and failed for that reason alone.

**The reboot test measured a ten-month clock jump, not a reboot.** With every other assertion passing, the
reboot section reported `c:study expected '11' got '0'`, which reads as a reboot losing a day's progress and
was not one. An emulator's clock returns to host time across `adb reboot`, and the script had set it to a date
written into the file, so the reboot moved the clock forward by that whole distance: the app settled across
every midnight in between - the loop that does it is capped at 48 - and by the time the assertion ran, a new
day had legitimately started with its counters at zero. The state was correct and the test had destroyed the
thing it was checking before it looked at it. The date now comes from today, which puts the post-reboot clock
*behind* the app's state instead of ahead of it, and a backwards adjustment is the one case the engine already
refuses to charge for.

That section now claims only what a device can show: the active task and its recorded progress survive a real
reboot. Charging downtime to Other needs a clock that moved forward while the device was down, which this
emulator cannot give, and asserting it on the device was how the script came to test the clock instead of the
app. The rule is verified where the clock can be controlled - `RoutineEngineTest.timestampAndRebootSettlement`
settles with `boot=true` and asserts both that the active task's progress is preserved and that twenty minutes
lands in Other. The script also settles once at the post-reboot clock before measuring a resume, because until
it does, its last settle is in this clock's future, every gap it computes is negative, and a 70-second jump
charges nothing - which looks exactly like a task failing to resume after boot.

**The evidence directory kept a failure note for a screen the same run had captured.** A screen whose dump
fails writes `<screen>.xml.err` beside it, and the evidence step copies those into the branch. When a later
run captured the screen successfully, nothing removed the earlier note - the step restores deleted evidence
on purpose, so a lane that fails before producing any does not commit the deletion of the last good report -
so `dist/ci-logs/linux/` carried "no dump: uiautomator never reached an idle window and the app-side dump
failed" for `411x914-f1.0-light/onboarding-1.xml` next to a `capture.txt` that records `captured
onboarding-1 (70750 bytes png, 42398 bytes hierarchy from app)`. Both were true of some run; only one was
true of this one, and nothing said which. Per-configuration evidence is now cleared before it is copied, and
copied under its real name into `ui/` rather than beside the lane's own logs with every slash turned into an
underscore - the mangling had produced a second copy of the gate report, `dist_ui_layout-gate.md`, sitting
next to `layout-gate.md` with nothing to distinguish them.

The restore still covers what it was written for: the lane's own logs, which a run without a device cannot
produce. What it no longer covers is a file whose absence *is* the result.

**The APK in the tree could not be attributed to any build.** `dist/24h-activity-tracker.apk` was tracked -
force-added past a `.gitignore` that excludes both `dist/` and `*.apk` - and it came in with the imported
v1.3.51 baseline. Its digest matched neither that release's published asset nor anything this branch builds,
and it sat at the path the README tells a reader to install from, so following the instructions meant
installing the shipped, bug-reported build and calling it the current one. It is untracked now: `build.sh`
still writes it there locally, and the signed asset on the release is the artifact of record. The evidence
steps in both lanes used to `git checkout --` that path before rebasing, because a rebuilt tracked binary
left the tree dirty and an earlier attempt reported success without pushing anything; an untracked build
output cannot do that, so the line went with it.

**A swipe written as a fraction of the display is a guess about where the scroll view is.** The new-task
sheet's `-scrolled` capture dragged from 80% of the display height to 40%, and on a bottom-sheet dialog 80%
is in the sheet's fixed footer, below the scroll view: the drag scrolled nothing, the tree came back
identical, and the capture's own report said the sheet "reports a container that can scroll vertically" -
which is the honest reading, that the gesture had never landed inside it. `tools/ui-find.py` gained
`--attr NAME`, because no label identifies a scroll container, and `--box`, because a swipe needs a rectangle
and not a point. The capture now drags inside the scroller the dump names, keeping an eighth of its height at
each end so the gesture neither starts nor finishes outside it, and falls back to the display fraction only
when nothing in the sheet can scroll vertically. The warning prints the rectangle it dragged inside.

The report of what that drag did was wrong in the same way the drag was. It warned that "the swipe that
left its tree unchanged did not scroll it" whenever the sheet had a vertical scroller at all - a statement
about the flag, not about the gesture - so the first run with the drag aimed properly took the 320x568
font-scale-2.0 sheet's tree from 9,042 bytes to 13,224, revealing the content below the fold that this
capture exists to check, and the line beside it said the drag had not scrolled anything. It now compares
the two trees and says which of three things happened: the sheet scrolled, and by how much; a scroller was
there and the drag did not move it; or nothing was below the fold, so the two trees have to match. That
last case tells `capture()` the duplicate is expected, which retires the only identical pair in the run
that is identical on purpose - and leaves the warnings that mean something standing alone.

**A third step reported success while delivering nothing, and it had been failing 66 assertions on every run
it ever made.** Giving the step the script's exit status - it ended with `echo "static-checks exit: $?"`,
whose own status is 0 - published the report for the first time, and the report said `failures: 66`. Two
causes, and neither was in the app.

`set -o pipefail` with `echo "$DUMP" | grep -q PATTERN`. `grep -q` exits the moment it matches, `echo` then
gets EPIPE writing what is left, and pipefail makes the pipeline's status 141 - so a match read as a failure.
That was 61 of the 66: every resource id, layout, drawable and dex-class check, all of which had found
exactly what they were looking for. The log said as much, in `echo: write error: Broken pipe` above each one,
and the proof that the patterns were sound is that the single resource check against a short variable passed.
Dumps now go to files, and greps read files: no pipe, nothing to break.

Five were patterns written from memory of aapt2's output instead of from it. `minSdkVersion:'26'` was looked
for as `sdkVersion:'26'`; `uses-permission: name='X'` as `uses-permission:'X'`; and three components were
looked for by their fully-qualified names when the manifest declares them dot-relative, so the compiled
manifest carries `.MainWidgetProvider` and never `com.timeline24.tracker.MainWidgetProvider`. The permission
patterns mattered most, because three of them assert that a permission is *absent*: a pattern that cannot
match anything passes on any artifact whatever, so "no INTERNET permission (fully offline)" had been a
statement about the pattern rather than about the APK.

Which is why the script now has `--self-test`, running in the build job on every push and needing no SDK. A
good fixture has to pass every check, and a bad one - INTERNET added, versionCode stale, minSdk lowered,
BOOT_COMPLETED removed, a receiver unregistered, a resource id and a class dropped, the signature broken -
has to be caught mutation by mutation, so a vacuous negative check now fails the self-test instead of
blessing every artifact it is ever pointed at. The fixtures are real aapt2 output taken from the run that
first committed it, because a fixture invented from memory is how the patterns came to be wrong in the first
place. The self-test found two defects on its first run and one of them was its own: it reset the failure
counter it shared with the real run before each expectation, so the good fixture's verdict was recorded and
then discarded, and it printed FAIL while exiting 0. The same defect, one level up. It keeps its own tally.

Publishing the report took the failures from 66 to 1, and the survivor was the same mistake in a third
place: the dex check carried a handwritten list of classes and put `Fmt` in the root package, where it has
never lived. It is `core/Fmt.java`, and the APK had contained `Lcom/timeline24/tracker/core/Fmt;` all along.
`build.sh` compiles every `.java` under `app/src/main/java`, so the tree *is* the list - the check now derives
its expectations from it, and the self-test's fixture derives its dex from it too, because a fixture written
by hand would drift from the source exactly as the check did and then prove only that the two agree with each
other. It also asserts the generated `BuildConfig` is in the dex, which is the proof that the version the
About screen shows was compiled in rather than typed a second time. Deriving the list changed the wording of
its failures, and the self-test's expectation for a dropped class stopped matching - caught by the self-test
on its first run, which is the only reason it was caught at all.

The report now reads `failures: 0` against 75 checks, and it names the artifact it judged: versionCode 7,
versionName 1.4.0, 296,057 bytes and a digest. That digest needs a caveat. Three CI builds of the same
application source produced three different sha256 values, because zip entry timestamps vary between runs, so
the APK is not bit-reproducible and a digest identifies a build rather than a source state. Anyone comparing a
local build against the published asset will get a mismatch that means nothing; the version, the signature and
this report are what to compare, and the report is committed beside the digest it is talking about.

Three things follow. The step's exit status is now the script's, with the failure in an annotation. Its
report is teed into `dist/ci-logs/linux/apk-checks.txt`, because the script's own log lives at
`dist/ci-logs/static-checks.log`, which no step committed - so the built artifact's version, size and digest
were readable nowhere, and the release names itself from the manifest rather than from the APK it attaches.
And the version check compares the artifact against the manifest instead of asking whether a version is
merely present: `build.sh` generates `BuildConfig` from the manifest and the release names itself from the
manifest, so a package that disagreed would put one version on the release page and another in Settings, and
"present" would have passed it. Both separators are accepted, since the point is the value and not the
punctuation, and neither being present fails loudly with `absent`.

Making that step blocking needed the steps behind it fixed first. A step with no `if:` implies `success()` of
everything above it, so the KVM rule, the boot, the layout self-test, the launch gate and the capture would
all have been skipped by a static-check failure - one lane's problem becoming a run that verified nothing,
which is what happened when the layout gate failed and the end-to-end step reported "skipped". They carry
`always()` now, in both lanes, matching the layout gate and the end-to-end step that already had it. And the
release job verifies the artifact before publishing it: it builds and attaches the APK, and the static checks
live in a lane it does not depend on, so a package with the wrong version or an invalid signature could be
published without anything objecting.

**Two steps reported success while delivering nothing.** The evidence step pushes the run's logs to the
branch, which is the only channel a device result can arrive through, and three runs finishing eight minutes
apart all rewrote the same files: the second and third hit a rebase conflict, retried the identical failing
command eight times, printed "push failed" and exited 0. The branch kept the oldest run's report, which
looked exactly like the newest one. The pull is now `-X theirs`, which during a rebase means the commit being
replayed, so the newest evidence wins, and a push that never happened is an annotation and a failure rather
than a silent success. Verified in a scratch repository before trusting it.

**The chips were 40dp, and the source rule had a hole exactly their shape.** With the capture pipeline
finally reporting the truth, the gate found 14 violations across four configurations and all 14 were real:
the choice chips in the new-task and edit-task sheets measured 54x40dp, 44x40dp, 59x40dp.
`Widgets.choiceChip` set a 40dp minimum, and those chips are the only way to pick a task template, a
duration, a day boundary or a recovery donor - seven call sites across six files. They are 48dp in both axes
now. The static rule that should have caught it first only inspected builders with "utton" in the method
name, so `choiceChip` and `iconChip` were invisible to it; it now covers any builder that makes its view
clickable, in both axes, and reports 7 errors against the shipped tree including
`choiceChip() sets a 40dp minimum height`.

Before that, one run reported **404 violations** and almost none were real, because the app-side dump
reported every child a scroll view had laid out below its viewport - measured, positioned, invisible. The
rule written to catch a button pushed off the display fired instead on every row of every long list in the
app. The dump now drops anything an ancestor clips away and reports two rectangles per node, and the gate
judges position by the visible one and size by the view's own. 404 became 14.

**The palette had never been measured.** `tools/check-contrast.py` computes WCAG 2.1 ratios from the theme
attributes, the colour table and `Palette.SWATCHES` - the same sources the app reads - for all three themes
and all sixteen accents: 68 pairings. Run over the shipped v1.3.51 colours, 16 fail; over the current tree,
none, and CI requires both. Muted text was at 3.26:1 on a dark card, outlines at 1.3:1, light-theme positive
text at 2.56:1, and the light theme's default accent at 2.89:1. The locked task identity colours were left
alone, so the light theme gained `accent_light`, `positive_light` and `negative_light` - same hues, lightness
dropped until the ratio clears. The deeper defect was a rule, not a colour: `Palette.onColor` picked a
label's ink by perceived luminance against a 0.62 threshold, which is not the WCAG measure, and chose the
weaker ink for five of the sixteen accents including coral and emerald. It now picks the larger measured
ratio, which cannot fall below 4.58:1 for any colour. Two pairings are reported and deliberately not
required, with the reason printed beside them, because a check that fails on what the standard does not
require is how the ones that matter get ignored.

**Two controls that said one thing and did another (`274377c`).** An audit of all 52 listeners for the two
shapes that leave a button in place but hollow. Today's "Add widget to home screen" switched to the Settings
tab, which cannot add a widget either; it now calls `requestPinAppWidget`, and falls back to the tab when the
launcher cannot pin. The split editor's "Add part" returned silently at the twelve-part maximum while looking
live; it now dims itself, the way the remove buttons already did at their end of the range.

## What the verification itself got wrong

This is the larger part of the log, and the part worth keeping.

- **`adb` was not on `PATH` in the Linux lane** (`47b7028`). `emulator-boot.sh` used an absolute path, so the
  emulator booted while the launch gate and the capture script used a bare `adb` and silently did nothing:
  0-byte logs and an empty focus string, which read as an app crash. An empty focus string or a 0-byte device
  log now means the tool never ran, and both scripts resolve `adb` the same way and fail loudly.
- **A failed step skipped every step after it.** The evidence step was gated on the job succeeding, so it
  produced nothing exactly when there was something to see. Both evidence steps run on `always()`.
- **Annotations carried nothing.** The gate wrote its findings to the job log, which is not readable from
  here, so a failure said only "Process completed with exit code 1". Both gates now emit `::error title=…::`.
- **GitHub returns at most 10 annotations per level.** The first ten findings, all from one configuration,
  silently hid the other three. The gate publishes one annotation carrying the whole report, newlines escaped
  as `%0A`.
- **The gate was auditing stale hierarchies** (`65899dc`). `uiautomator dump` leaves the previous file in
  place when it cannot reach an idle window, and writes its complaint into the file when the bridge returns no
  root node; an emptiness test accepted both. One run reported a `Switch` at byte-identical bounds on three
  different screens and handed the settings tree to three others. Dumps are now validated for size and for an
  XML declaration, the device file is removed before each attempt, provenance is recorded per dump, and a
  capture with no valid dump fails loudly as a required capture.
- **The two screens that never go idle could not be dumped at all.** Today repaints a countdown once a second
  and the first-run tour sits above it. The app writes its own tree on request, in the same schema, to its own
  external files directory - no permission, no network, nothing written unless the extra is present. A sheet is
  its own window and its tree is not under the activity's, so `Sheet` publishes the open sheets and the dump
  takes the topmost one instead of the dimmed screen behind it.
- **Only one configuration in four was ever captured.** The loop read its matrix from stdin and every `adb`
  call below inherited that stdin, so `adb shell` ate the remaining three lines. The matrix arrives on its own
  descriptor and every `adb` call gets an explicit empty stdin, which also stops them hanging.
- **Four settings rows reported "not tappable"** because a scroll view only lays out what is visible, so a row
  below the fold is absent from the dump entirely. `tap_text` scrolls and looks again.
- **`build.sh` opened with `rm -rf build dist`** (`da2adf7`), and `dist/` holds tracked evidence: the lanes
  commit their boot logs, capture logs, gate reports and logcat there. Every build deleted them, so a run that
  failed before producing evidence committed the deletion of the previous run's instead. That is what an
  earlier missing-evidence mystery was blamed on the macOS lane for. `build.sh` now removes only what it makes.
  The evidence steps restore tracked files they could not reproduce - deletions only, so a file this run wrote
  is never overwritten by last run's copy.
- **A compile error in a device lane was invisible.** The `build` job publishes its log tail as annotations;
  the device lanes printed nothing readable. Both now write `build.log` into the evidence they commit and
  publish the tail as annotations too. This is what surfaced
  `isRequestPinAppWidgetSupported cannot be applied to given types` - it takes no arguments.

## Infrastructure that had to be learned the hard way

- GitHub-hosted **Linux runners do expose `/dev/kvm`**, owned by `root:kvm`. A udev rule with mode `0666`,
  reloaded and triggered, plus `libglu1-mesa` and `libpulse0`, boots an emulator. Do not gate the lane on a
  `-w /dev/kvm` test.
- The **macOS lane cannot virtualise** (`kern.hv_support` is `0`) and is advisory only.
- **Emulator 37.3.10.0 exits on flags it does not recognise**, so `attempt_boot` retries without the cosmetic
  ones. A preview platform once removed `Tile.TILE_STATE_*`, so `build.sh` prefers the highest *stable*
  platform.
- Every `adb` call carries a `timeout`; a hung `adb logcat` once consumed an entire job.
- `ANDROID_HOME: ${{ env.ANDROID_HOME }}` inside a step's `env:` resolves to empty.
- A skip-ci marker anywhere in a commit message, including the body, suppresses the run.
- `git push` is rejected whenever a lane has pushed evidence, so every push starts with a rebase, and a
  rejected push means the commit is not on the remote.

## State at the time of writing

Version 1.3.51, versionCode 6 in the manifest; the overhaul targets **1.4.0 / versionCode 7**. 46 Java files,
330 strings in each of English and Hindi, 114 vector drawables, no runtime dependencies and no `INTERNET`
permission. Static rules: 0 errors, 0 warnings. Engine tests: 53 methods, 160 assertions, green in CI.
Device: boots, launches without crashing, holds focus. The layout gate's findings for all four configurations
are pending - see `docs/IMPROVEMENT_PLAN.md`.
