#!/usr/bin/env python3
"""Contrast ratios for every pairing the design system actually puts on screen.

The palette is chosen by hand and nothing ever measured it, so "the muted text colour is readable" was an
assumption. This checks it: WCAG 2.1 relative luminance and contrast ratios, computed from the same sources
the app reads at runtime - the theme attributes in res/values/styles.xml, the colours in
res/values/colors.xml, and the swatches in core/Palette.java.

Ratios required:
  4.5:1  body text, and the label on a filled button
  3.0:1  large text, and non-text contrast - borders, icons and controls against what sits next to them

A foreground with an alpha byte is composited over its background first, because that is what the eye sees.

Usage:
    tools/check-contrast.py [--root DIR] [--min-text 4.5] [--min-ui 3.0] [--quiet] [--verbose]

--root points at another checkout of app/src/main's parent, so the check can be run over the shipped
v1.3.51 palette and required to fail there: a rule that passes on the build it was written to catch
is not measuring anything.

Exits non-zero when a pairing is below its minimum.
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def paths(root):
    return (os.path.join(root, "app/src/main/res/values/colors.xml"),
            os.path.join(root, "app/src/main/res/values/styles.xml"),
            os.path.join(root, "app/src/main/java/com/timeline24/tracker/core/Palette.java"))


COLORS, STYLES, PALETTE = paths(ROOT)

THEMES = ("AppTheme", "AppTheme.Light", "AppTheme.Amoled")

# Foreground, background, kind. "text" pairs are held to --min-text, "ui" pairs to --min-ui.
PAIRS = (
    ("tsTextPrimary", "tsBase", "text"),
    ("tsTextPrimary", "tsCard", "text"),
    ("tsTextPrimary", "tsRaised", "text"),
    ("tsTextSecondary", "tsBase", "text"),
    ("tsTextSecondary", "tsCard", "text"),
    ("tsTextSecondary", "tsRaised", "text"),
    ("tsTextMuted", "tsBase", "text"),
    ("tsTextMuted", "tsCard", "text"),
    ("tsPositive", "tsCard", "text"),
    ("tsNegative", "tsCard", "text"),
    ("tsAccent", "tsBase", "ui"),
    ("tsOutline", "tsCard", "ui"),
    ("tsOutline", "tsBase", "ui"),
    # The filled part of a progress bar against the track it sits in. A ring, a segment bar and the
    # donut all draw the accent over the track, and if those two are alike the widget tells the user
    # nothing about how much of the phase is left.
    ("tsAccent", "tsTrack", "ui"),
)

# Reported, never failing. WCAG does not require these, and a check that fails on something it does
# not require is how the ones that matter get ignored.
ADVISORY = (
    ("tsTrack", "tsCard",
     "the empty part of a progress bar against its surface; what has to be distinguishable is the "
     "filled part, which tsAccent on tsTrack checks"),
    ("tsOutline", "tsRaised",
     "a hairline on a raised surface, which is decoration rather than the only boundary of a control"),
)

# The widget cannot read theme attributes, so WidgetRenderer picks explicit colours. Same rules,
# checked once against the palette rather than per theme.
WIDGET_PAIRS = (
    ("widget_dark_text", "widget_dark_base", "text"),
    ("widget_dark_text", "widget_dark_card", "text"),
    ("widget_dark_text", "widget_dark_row", "text"),
    ("widget_dark_muted", "widget_dark_card", "text"),
    ("widget_dark_muted", "widget_dark_row", "text"),
    ("widget_light_text", "widget_light_base", "text"),
    ("widget_light_text", "widget_light_card", "text"),
    ("widget_light_text", "widget_light_row", "text"),
    ("widget_light_muted", "widget_light_card", "text"),
    ("widget_light_muted", "widget_light_row", "text"),
)


def fail(message):
    print("check-contrast: %s" % message)
    sys.exit(2)


def parse_hex(value):
    """#RGB, #RRGGBB or #AARRGGBB to an 0xAARRGGBB int, or None."""
    value = value.strip()
    if not value.startswith("#"):
        return None
    digits = value[1:]
    if len(digits) == 3:
        digits = "".join(c * 2 for c in digits)
    if len(digits) == 6:
        digits = "FF" + digits
    if len(digits) != 8:
        return None
    try:
        return int(digits, 16)
    except ValueError:
        return None


def read_colors():
    try:
        with open(COLORS, encoding="utf-8") as handle:
            source = handle.read()
    except OSError:
        fail("cannot read %s" % COLORS)
    colours = {}
    for name, value in re.findall(r'<color\s+name="([^"]+)"\s*>([^<]*)</color>', source):
        parsed = parse_hex(value)
        if parsed is not None:
            colours[name] = parsed
    if not colours:
        fail("no colours found in %s" % COLORS)
    return colours


def read_themes(colours):
    try:
        handle = open(STYLES, encoding="utf-8")
    except OSError:
        fail("cannot read %s" % STYLES)
    with handle:
        source = handle.read()
    themes = {}
    for block in re.findall(r'<style\s+name="([^"]+)"[^>]*>(.*?)</style>', source, re.S):
        name, body = block
        if name not in THEMES:
            continue
        attrs = {}
        for attr, value in re.findall(r'<item\s+name="([^"]+)"\s*>([^<]*)</item>', body):
            value = value.strip()
            if value.startswith("@color/"):
                resolved = colours.get(value[len("@color/"):])
            else:
                resolved = parse_hex(value)
            if resolved is not None:
                attrs[attr] = resolved
        themes[name] = attrs
    missing = [name for name in THEMES if name not in themes]
    if missing:
        fail("no such theme in %s: %s" % (STYLES, ", ".join(missing)))
    return themes


def read_swatches():
    """Palette.SWATCHES in order, resolved through the constants it is built from."""
    try:
        handle = open(PALETTE, encoding="utf-8")
    except OSError:
        fail("cannot read %s" % PALETTE)
    with handle:
        source = handle.read()
    constants = {}
    for name, value in re.findall(
            r'static\s+final\s+int\s+(\w+)\s*=\s*(0[xX][0-9A-Fa-f]{8})', source):
        constants[name] = int(value, 16)
    block = re.search(r'SWATCHES\s*=\s*\{(.*?)\}', source, re.S)
    if not block:
        fail("cannot find Palette.SWATCHES")
    # Comments come out before the split, not after: every entry carries one ("AMBER,  // 1"), and
    # splitting first put the value at the end of the previous fragment, so sixteen of the seventeen
    # swatches were silently dropped and the check reported that it had covered them.
    body = re.sub(r"/\*.*?\*/", "", block.group(1), flags=re.S)
    body = re.sub(r"//[^\n]*", "", body)
    swatches = []
    for entry in body.split(","):
        entry = entry.strip()
        if not entry:
            continue
        if entry in constants:
            swatches.append((entry, constants[entry]))
            continue
        try:
            value = int(entry, 16) if entry.lower().startswith("0x") else int(entry, 0)
        except ValueError:
            fail("cannot resolve swatch %r" % entry)
        if value == 0:
            # Index 0 is COLOR_AUTO: the task's own family colour, never an accent of its own, and
            # Ds only reads a stored index above it.
            continue
        swatches.append((entry, value | 0xFF000000))
    if not swatches:
        fail("Palette.SWATCHES is empty")
    return swatches


def channels(argb):
    return ((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF)


def composite(foreground, background):
    """What the eye sees: foreground over background, honouring the alpha byte."""
    alpha = (foreground >> 24) & 0xFF
    if alpha == 255:
        return channels(foreground)
    out = []
    for front, behind in zip(channels(foreground), channels(background)):
        out.append(int(round(front * alpha / 255.0 + behind * (255 - alpha) / 255.0)))
    return tuple(out)


def luminance(rgb):
    def linear(value):
        value /= 255.0
        return value / 12.92 if value <= 0.03928 else ((value + 0.055) / 1.055) ** 2.4
    red, green, blue = (linear(value) for value in rgb)
    return 0.2126 * red + 0.7152 * green + 0.0722 * blue


def ratio(foreground, background):
    lighter = luminance(composite(foreground, background))
    darker = luminance(channels(background))
    if lighter < darker:
        lighter, darker = darker, lighter
    return (lighter + 0.05) / (darker + 0.05)


DARK_INK = 0xFF0E141B
LIGHT_INK = 0xFFFFFFFF


def on_color(background):
    """Palette.onColor, reimplemented exactly: the label colour a filled button gets.

    Both pick the ink with the larger measured ratio, so this stays a real check - if the app ever
    goes back to a threshold, or to a single ink, the pairing below fails here.
    """
    return DARK_INK if ratio(DARK_INK, background) >= ratio(LIGHT_INK, background) else LIGHT_INK


def main(argv):
    global COLORS, STYLES, PALETTE
    min_text, min_ui, quiet, verbose = 4.5, 3.0, False, False
    index = 0
    while index < len(argv):
        arg = argv[index]
        if arg == "--root":
            index += 1
            COLORS, STYLES, PALETTE = paths(os.path.abspath(argv[index]))
        elif arg == "--min-text":
            index += 1
            min_text = float(argv[index])
        elif arg == "--min-ui":
            index += 1
            min_ui = float(argv[index])
        elif arg == "--quiet":
            quiet = True
        elif arg == "--verbose":
            verbose = True
        else:
            fail("unknown argument %s" % arg)
        index += 1

    colours = read_colors()
    themes = read_themes(colours)
    swatches = read_swatches()

    problems = []
    checked = 0
    worst = None

    for theme in THEMES:
        attrs = themes[theme]
        for front, behind, kind in PAIRS:
            if front not in attrs or behind not in attrs:
                problems.append("%s: theme defines neither %s nor %s" % (theme, front, behind))
                continue
            value = ratio(attrs[front], attrs[behind])
            needed = min_text if kind == "text" else min_ui
            checked += 1
            if worst is None or value < worst[0]:
                worst = (value, theme, front, behind)
            if value < needed:
                problems.append("%s: %s on %s is %.2f:1, needs %.1f:1"
                                % (theme, front, behind, value, needed))
            elif verbose:
                print("  %-16s %-16s on %-10s %6.2f:1" % (theme, front, behind, value))

    for front, behind, kind in WIDGET_PAIRS:
        if front not in colours or behind not in colours:
            problems.append("widget palette has no %s or no %s" % (front, behind))
            continue
        value = ratio(colours[front], colours[behind])
        needed = min_text if kind == "text" else min_ui
        checked += 1
        if worst is None or value < worst[0]:
            worst = (value, "Widget", front, behind)
        if value < needed:
            problems.append("widget: %s on %s is %.2f:1, needs %.1f:1"
                            % (front, behind, value, needed))
        elif verbose:
            print("  %-16s %-16s on %-10s %6.2f:1" % ("widget", front, behind, value))

    # A filled button puts its label on the accent, and the accent is any swatch the user picks.
    for name, swatch in swatches:
        label = on_color(swatch)
        value = ratio(label, swatch)
        checked += 1
        if worst is None or value < worst[0]:
            worst = (value, "Palette", "onColor(%s)" % name, name)
        if value < min_text:
            problems.append("Palette: onColor(%s) on %s is %.2f:1, needs %.1f:1"
                            % (name, name, value, min_text))
        elif verbose:
            print("  %-16s %-16s on %-10s %6.2f:1" % ("Palette", "onColor", name, value))

    advisory = []
    for theme in THEMES:
        attrs = themes[theme]
        for front, behind, reason in ADVISORY:
            if front in attrs and behind in attrs:
                advisory.append("%s: %s on %s is %.2f:1 - %s"
                                % (theme, front, behind, ratio(attrs[front], attrs[behind]), reason))

    if problems:
        print("check-contrast: %d of %d pairing(s) below minimum" % (len(problems), checked))
        for problem in problems:
            print("  %s" % problem)
        return 1
    if not quiet:
        print("check-contrast: %d pairing(s) across %d theme(s) and %d swatch(es), worst %.2f:1 (%s)"
              % (checked, len(THEMES), len(swatches), worst[0],
                 "%s %s on %s" % (worst[1], worst[2], worst[3])))
        if advisory and verbose:
            print("  not required, for the record:")
            for line in advisory:
                print("    %s" % line)
        print("check-contrast passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
