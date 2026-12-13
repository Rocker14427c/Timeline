# UI audit

This is the record of how the interface is checked, what the checking found, and what it cannot see. It
exists because "does this screen fit?" cannot be answered by reading the source, and because an audit that
only reports success is not an audit.

Three independent layers, each able to fail on its own:

| Layer | Tool | Runs on | Blocks? |
| --- | --- | --- | --- |
| Source rules | `tools/check-ui-layout.py` | The `build` job, no device | Yes |
| Palette rules | `tools/check-contrast.py` | The `build` job, no device | Yes |
| Device rules | `tools/ui-gate.py` | The `ui-verify` job, over dumps from a booted emulator | Yes |
| On-device audit | `ui/LayoutCheck.java` | The user's own phone, long press on the About row in Settings | Reports, does not block |

The first two are wired into `.github/workflows/build.yml`. The third is in the shipped app: it applies the
same four rules to the live view tree and shows the result in a sheet, together with the display size, the
density, the font scale and the bar insets that device actually has. It needs no permission and no network,
and it writes nothing unless the CI lane asks it for a hierarchy dump.

## Layer 1: source rules

`tools/check-ui-layout.py` parses the Java sources. It cannot see a laid-out screen, so it only encodes the
mistakes that are visible in the code that builds one.

| Rule | Severity | What it catches |
| --- | --- | --- |
| `overlay-in-shell` | error | A full-screen overlay added to the shell instead of the content view, so it is laid out *below* the tab bar rather than over it |
| `overlay-must-scroll` | error | An overlay with no `ScrollView`, so a page taller than the screen clips its own buttons at a large font scale |
| `row-summary-misplaced` | error | A settings row that passes `null` as the summary and puts the explanation in the trailing slot, which squeezes the weighted title to a sliver |
| `trailing-prose` | error | More than 40 characters in a row's trailing slot (`--max-trailing`) |
| `small-touch-target` | error | A builder in `Widgets.java` whose minimum width or height is under 48dp |
| `row-summary-long` | warning | A summary over 100 characters (`--max-summary`), which grows a row to three or four lines |

**The rules are checked against the build they were written to catch.** With `--against DIR` the script runs
over a second tree and passes only if that tree has errors *and* the current tree has none, so a rule cannot
be quietly loosened until it flags nothing. The comparison tree in CI is the shipped v1.3.51 source, fetched
from the `Usable-many-bugs-v1.3.51` branch.

Against that tree the rules report **6 errors and 3 warnings**:

```
ERROR   overlay-in-shell        MainActivity.java:417
ERROR   overlay-must-scroll     ui/Onboarding.java:1
ERROR   row-summary-misplaced   ui/SettingsScreen.java:317
ERROR   small-touch-target      ui/Widgets.java:89    filledButton()  44dp minimum
ERROR   small-touch-target      ui/Widgets.java:102   tonalButton()   44dp minimum
ERROR   small-touch-target      ui/Widgets.java:115   textButton()    44dp minimum
warning row-summary-long        ui/SettingsScreen.java:207   128 characters
warning row-summary-long        ui/SettingsScreen.java:233   141 characters
warning row-summary-long        ui/SettingsScreen.java:250   144 characters
```

Against the current tree: **0 errors, 0 warnings**.

## Layer 2: device rules

`tools/ui-gate.py` parses `uiautomator` hierarchy dumps together with `dumpsys window displays`, and applies
four rules to every node:

| Rule | What it catches |
| --- | --- |
| `outside-display` | A control whose bounds leave the display - the shipped first-run tour's buttons, which made the app unusable |
| `system-bar` | A control under the status or navigation bar, where the system owns the touch. Whole-display backdrops are exempt, and a control *inside* a backdrop is still flagged |
| `touch-target` | A clickable control under 48dp in either axis. `ScrollView` and `AbsListView` are exempt from the size rule: they are containers, not targets |
| `zero-size` | A control with no area at all, which is invisible but still in the tree |

The bar frames come from the `dumpsys` output, taken by name (`mPhysicalFrame`, `mStableFrame`) because the
format differs between releases. When no frame can be found the report says `barSource: unavailable` rather
than passing silently.

Four configurations are captured, chosen to include the worst case the acceptance criteria name:

| Configuration | Pixels | Density | Font scale | Night |
| --- | --- | --- | --- | --- |
| `411x914-f1.0-dark` | 1080x2400 | 420 | 1.0 | yes |
| `411x914-f1.0-light` | 1080x2400 | 420 | 1.0 | no |
| `360x640-f2.0-dark` | 1080x1920 | 480 | 2.0 | yes |
| `320x568-f2.0-light` | 640x1136 | 320 | 2.0 | no |

The last is 320dp wide at twice the font scale: the smallest and largest at once.

`--self-test` covers all four rules with fixtures and needs no device, so a broken rule fails before it can
silently pass a broken screen.

## Layer 1b: palette rules

`tools/check-contrast.py` computes WCAG 2.1 contrast ratios from the same sources the app reads at
runtime - the `ts*` theme attributes in `res/values/styles.xml`, the colours in `res/values/colors.xml`,
and the swatches in `core/Palette.java` - for all three themes and all sixteen selectable accents. Body
text and the label on a filled button are held to 4.5:1; borders, icons and the filled part of a
progress bar to 3:1. A foreground with an alpha byte is composited over its background first, because
that is what the eye sees. 68 pairings, all passing.

Nothing had ever measured the palette before this. Run over the shipped v1.3.51 colours, **16 pairings
fail**; run over the current tree, none do, and CI requires both results.

| Finding in the shipped palette | Was | Now |
| --- | --- | --- |
| Muted text on a card, dark theme | 3.26:1 | 4.65:1 |
| Muted text on the base, light theme | 3.26:1 | 4.60:1 |
| Outline on a card, dark / light / AMOLED | 1.32 / 1.36 / 1.28:1 | 3.13 / 3.13 / 3.39:1 |
| Positive text on a card, light theme | 2.56:1 | 4.95:1 |
| Negative text on a card, light theme | 3.11:1 | 4.61:1 |
| Default accent on the base, light theme | 2.89:1 | 3.56:1 |
| Label on coral / emerald / sky / blue / indigo accents | 3.11 / 2.56 / 2.14 / 2.54 / 2.98:1 | 4.6:1 or better |

Two of those were not colour choices but a wrong rule. `Palette.onColor`, which picks the ink for a
label drawn on an accent, compared *perceived* luminance against a 0.62 threshold; that is not the
WCAG measure, and it chose the weaker of the two inks for five of the sixteen accents - including coral
and emerald, two of the three colours every new schedule starts with. It now picks whichever ink has
the larger measured ratio, which cannot fall below 4.58:1 for any colour, because the black and white
ratios against one colour multiply to 21.

The task identity colours are a locked contract and were not touched. The light theme could not darken
`study` and `positive` in place, so it gained `accent_light`, `positive_light` and `negative_light`:
the same hues at a lightness that clears the ratio, used only where the theme needs text or an accent.

Two pairings are reported but deliberately not required, with the reason printed next to them: the
empty part of a progress bar against its surface, and a hairline on a raised surface. WCAG asks that
the *filled* part of an indicator be distinguishable, which `tsAccent` on `tsTrack` checks at 3.10:1 in
the worst theme. A check that fails on something the standard does not require is how the ones that
matter get ignored.

### What the device rules found

Run `49013100138` produced the first readable device evidence. Ten findings, all `touch-target`, all on the
Customize screen of `411x914-f1.0-dark`:

```
ImageView 36x48dp   drag handle            [74,1161][169,1287]  (and one more row)
ImageView 40x48dp   move up / move down    6 nodes across 3 rows
ImageView 44x48dp   row overflow           [890,739][1006,865]  (and two more rows)
```

The cause was not the helper: `Widgets.iconButton` asks for a 48dp minimum, but every call site overrode it
with an explicit `new LinearLayout.LayoutParams(ds.dp(36), ds.dp(48))`, and an exact measure spec wins over
`setMinimumWidth`. The gate measured what shipped, not what the helper intended. All eight sites are now 48dp,
and the Customize row carries four controls instead of six, because six fixed widths left the task's own name
about 58dp at 320dp wide.

### What the audit itself got wrong

The next run reported nine violations that could not all be true: the same `Switch` at byte-identical bounds
on three different screens, and three screens whose "hierarchy" was 60 bytes long.

`uiautomator dump` leaves the previous file in place when it cannot reach an idle window, and writes its own
complaint into the file when the accessibility bridge returns no root node. An emptiness test accepted both.
So one screen's tree was audited as another's, and three error messages were audited as though they were view
trees. The gate was not wrong about the rules; it was being handed the wrong evidence, and reporting it
confidently.

Three things changed as a result:

- A dump is validated for size and for an XML or `hierarchy` declaration, and the device file is removed
  before each attempt, so a failed capture fails loudly as a *required capture* instead of being attributed to
  whatever screen came before.
- Today repaints a countdown once a second and the first-run tour sits above it, so those windows never go
  idle and `uiautomator` can never dump them - the two screens most worth auditing on a first run. The app now
  writes its own tree on request, in the same schema, to its own external files directory. A sheet is a
  separate window whose tree is not under the activity's, so `Sheet` publishes the open sheets and the dump
  takes the topmost one rather than the dimmed screen behind it.

  The next run proved both halves of that, and found a second reason to prefer it. Every configuration
  produced dumps for the tour and for Today marked `from app` (51 KB each) while the idle screens came
  `from uiautomator`. And the capture labelled `picker-theme` came back **byte-identical to the settings
  screen** - 37,124 bytes, the same file - while its screenshot plainly showed a sheet: with a dialog open,
  `uiautomator` dumped the activity behind it. The app-side dump is therefore the primary source and
  `uiautomator` the fallback, which is the reverse of the obvious order.
- Every dump's provenance is recorded in the capture log (`from uiautomator` / `from app`), and the gate
  report is committed to `dist/ci-logs/linux/layout-gate.md`. A finding can now be traced to the file it came
  from.

Only one of the four configurations was ever audited, for an unrelated reason: the capture loop read its
configuration matrix from stdin and every `adb` call below inherited that same stdin, so `adb shell` consumed
the remaining three lines and the loop ended. The matrix now arrives on its own descriptor and every `adb`
call gets an explicit empty stdin.

### Reading a failure

Two limits are worth knowing before trusting a report:

- **GitHub returns at most 10 annotations per level.** One annotation per finding silently hid every
  configuration after the first. The gate now publishes a single annotation carrying the whole report, with
  newlines escaped as `%0A`, and the full report is committed as a file.
- **Job logs and artifacts are not readable from this environment.** Only annotations and files a job commits
  come back. That is why the evidence is committed to the branch at all, and why a build failure in a device
  lane now publishes its log tail as annotations as well as writing `build.log` into the evidence.

## Layer 3: the on-device audit

`ui/LayoutCheck.java` is the same four rules against the live tree, reachable by a long press on the About row
in Settings. It reports the display size in dp and px, the density, the font scale, and the status and
navigation bar insets - or that the bars could not be read - then up to 24 findings, each named by the control's
own text or content description.

It exists because the emulator is not the user's phone. A device with a cutout, a three-button bar, a display
size the user has changed, or a font scale this project never guessed at produces geometry that no CI lane can
reproduce, and the person holding it can read the answer immediately.

## What this audit cannot see

Stated plainly, because an audit that implies more coverage than it has is worse than none:

- **No screen reader testing.** Content descriptions are set and the touch targets are the right size, but
  TalkBack focus order, live-region announcements and heading structure have never been exercised.
- **No human has looked at a screenshot.** The lanes capture PNGs as artifacts; the rules read geometry, not
  aesthetics. Contrast is measured against the palette the themes declare, not against rendered pixels, so
  anything that tints, blends or overlays at runtime - a task colour at partial alpha over a card, a scrim,
  a chart line - is not covered.
- **Emulator only, and one lane.** `ui-verify` boots a Linux emulator with KVM. The macOS lane cannot
  virtualise at all (`kern.hv_support` is `0` on those runners) and is advisory. No physical device has run
  this build.
- **No rotation, no split screen, no foldable.** The captures are portrait at four fixed sizes.
- **No input-method testing.** Sheets resize for the keyboard (`SOFT_INPUT_ADJUST_RESIZE`), but no lane opens
  a keyboard and re-audits.
- **No configuration has yet produced a complete report.** All four are now captured, but the run that
  proved it was cut off by its own time budget halfway through the fourth, so the gate never ran over them.
  The findings for the light theme, for 360x640 and for 320x568 at font scale 2.0 are pending, not absent.
- **The tour has never been audited past its first page, and Today has not been audited at all.** Labels could
  not be found on either, so the tour was never advanced or dismissed and the three captures named `today`,
  `today-fresh` and `today-live` were the tour's tree again - byte-identical to `onboarding-1`. The label
  search now uses the same dump source as the captures; until a run shows pages 2 to 4 and a Today tree that
  differs from the tour's, neither screen has been checked.
- **A rule only catches the mistake it was written for.** The six source rules and four device rules encode
  specific defects, all of which really shipped. They are not a proof that the interface is correct.
