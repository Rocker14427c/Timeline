# Improvement plan

What is left, in the order it should be done, with the check that would prove each item finished. Items are
ordered by what blocks a release, then by what a user would notice, then by debt.

## 1. Blocking the release

**Read the layout gate's report for all four configurations.** Until the stdin fix, only `411x914-f1.0-dark`
was ever captured, so three quarters of the acceptance criteria - light theme, 360x640 at font scale 2.0, and
320x568 at font scale 2.0 - have never been audited at all. Their findings are unknown, not absent.

- *Check:* `dist/ci-logs/linux/layout-gate.md` reports dumps from 4 configurations, and the capture log names
  the screens each produced. The consolidated annotation carries the same content.
- *Then:* every `outside-display`, `system-bar`, `touch-target` and `zero-size` finding is either fixed or
  recorded here with a reason. A finding that is left alone without a reason is how the shipped build got where
  it was.

**Confirm the app-side dump reaches the screens `uiautomator` cannot.** Today, the first-run tour and every
sheet opened above them never go idle, so they depend on `LayoutCheck.dumpHierarchy`. If that path fails, the
capture fails loudly as a required capture rather than quietly auditing the wrong screen - which is the correct
behaviour, but it means the release is blocked on it.

- *Check:* the capture log shows `from app` for `today`, `today-fresh`, `today-live`, `onboarding-*` and the
  `sheet-*` / `picker-*` screens, and `from uiautomator` for the idle ones. A run where every screen says
  `from app` means `uiautomator` is failing more than expected and is worth a look.

**Verify the sheet's insets on a device, not in reasoning.** The bottom sheet now pads by its own window's
navigation inset, read after it is shown. Whether a dialog window is laid out inside the stable frame or across
the whole display is exactly the kind of thing that differs between an emulator image and a phone, and the two
possible mistakes look different: buttons under the bar, or a bar's height of dead space above them.

- *Check:* the gate reports no `system-bar` finding on any `sheet-*` or `picker-*` dump, and the screenshots
  show the action row sitting just above the bar rather than floating well clear of it.

**Bump to 1.4.0 / versionCode 7 and publish.** The manifest is still `1.3.51` / `6`, which is the version the
bug reports were filed against. `BuildConfig` is generated from the manifest, so the manifest is the only place
to change. A commit message containing `[release` publishes from the branch; `RELEASE_NOTES.md` should carry
what the verification actually proved, not what was intended.

- *Check:* the release exists with the APK attached, `versionName` 1.4.0 and `versionCode` 7 readable from the
  built artifact, and the notes naming the configurations that were audited.

## 2. What a user would notice next

**The Customize row at 320dp.** Six controls became four, and the fixed widths now total 48+38+48 = 134dp of a
320dp row, leaving the name real room. That arithmetic has not been confirmed on a device at font scale 2.0,
where the name and its meta line are twice as tall and the row's 64dp minimum may no longer hold them.

- *Check:* no `touch-target` or `zero-size` finding on `customize` in `320x568-f2.0-light`, and the name is not
  ellipsised to nothing in the screenshot.

**Keyboard behaviour.** Sheets resize for the input method, but no lane opens a keyboard and re-audits. Every
form in the app - new task, rename, note, split parts - is typed into, and a sheet that resizes wrongly hides
the field being edited behind the keyboard.

- *Check:* a capture step that focuses the first editor in a sheet, waits for the input method, and dumps. The
  focused node's bounds must be above the keyboard's top edge. This needs the keyboard's frame, which
  `dumpsys window displays` does not give; `getRootWindowInsets` on the dialog does, which is what
  `LayoutCheck` already reads.

**Rotation.** Nothing in the app has ever been laid out in landscape. The charts, the schedule list and the
sheets all assume portrait. Either landscape is supported and audited, or it is locked and the manifest says
so - the current state is neither.

- *Check:* a landscape configuration in the capture matrix, or `android:screenOrientation` in the manifest with
  a note here saying why.

**Contrast — done.** `tools/check-contrast.py` measures 68 pairings across the three themes and all sixteen
accents, runs in the `build` job on every push, and is required to fail on the shipped v1.3.51 palette (16
pairings) while passing on this one. It found muted text at 3.26:1, outlines at 1.3:1, light-theme positive
text at 2.56:1, and an ink-selection rule that chose the weaker of black and white for five accents including
coral and emerald. All fixed; see `docs/UI_AUDIT.md`.

- *What is still open:* the check reads the palette the themes declare, so anything tinted, blended or
  overlaid at runtime is not covered - a task colour at partial alpha over a card, a scrim, a chart line.

## 3. Accessibility, which has never been tested

Everything here is unverified. The touch targets are the right size and content descriptions are set, which is
the floor, not the ceiling.

- **Screen reader focus order.** The tour, the sheets and the reorderable rows have never been traversed with
  TalkBack. A sheet that traps focus outside its own window, or a row whose handle is announced before its
  name, is unusable without being visibly broken.
- **Live regions.** The countdown on Today changes every second. If it is announced, it is unbearable; if it is
  not, the user has no way to know time is passing. It needs an explicit decision and a
  `setAccessibilityLiveRegion` call, not an accident.
- **Headings and grouping.** Screen sections are visual only. `AccessibilityNodeInfo` heading spans or
  `android:accessibilityHeading` would let a user jump between them.
- **The reorder path.** Move up / Move down in the overflow sheet exists precisely so reordering does not depend
  on a drag gesture, which is the right shape - but it has not been exercised with a screen reader, so the
  announcement after a move ("moved to position 3") is assumed rather than known.

*Check for all of it:* an emulator lane with TalkBack enabled driving the same captures, dumping
`content-desc` and focus state, plus a human pass. A lane can prove descriptions exist and focus lands
somewhere; only a person can say whether the app is usable this way.

## 4. Verification debt

- **No physical device has run this build.** Everything above comes from one Linux emulator lane. The macOS
  lane cannot virtualise (`kern.hv_support` is `0`) and produces diagnostics only; it should either be removed
  or kept explicitly as a log of that fact, because a lane that always fails teaches people to ignore failures.
- **The end-to-end lane is advisory.** It exercises a scripted path but does not block. Either it becomes
  blocking, or its script is folded into the capture lane so there is one device lane with one verdict.
- **A screenshot has never been looked at.** The rules read geometry. Colour, alignment, icon legibility and
  whether the charts are readable at 320dp are all unexamined. The PNGs are captured and uploaded as artifacts;
  nothing reads them.
- **Job logs are not readable from the authoring environment**, so every signal has to arrive as an annotation
  or a committed file. That constraint shaped this whole pipeline and will shape the next one; any new check
  has to publish its findings, not just its exit code.

## 5. Small, known, and not urgent

- `res/xml/widget_info.xml` has no `previewImage`, so the widget picker shows a placeholder.
- `WidgetRenderer.COLOR[]` duplicates `core/Palette.java`; the two can drift.
- `widget_preview.xml`'s mock text is not localised, so a Hindi user sees English in the picker preview.
- Pull request #2 is open against `Stable` and should be merged or closed deliberately.
- Tag `v1.3.5` is a superseded release that is not marked prerelease, so it still looks current in the release
  list next to `v1.3.51`.

## 6. If the work continues

In order: the gate report for all four configurations, then the sheet inset confirmation, then contrast as a
static check, then the keyboard capture, then a decision about landscape, then TalkBack. The release should not
wait on the last three, but the notes should say plainly which of them were done and which were not - the
shipped build's problem was never a shortage of intent, it was that nothing distinguished what had been
verified from what had been assumed.
