#!/usr/bin/env python3
"""Static layout rules for the parts of a layout bug that a hierarchy dump cannot see.

tools/ui-gate.py reads rendered hierarchies, so it needs a device and it sees geometry: a button
below the display, a control under the navigation bar, a tap target under 48dp. Two of the bugs this
project shipped are typographic rather than geometric - a title squeezed to a sliver by prose in the
slot next to it, and a row that grows to four times its content - and neither is visible in bounds
alone. These rules read the source instead, so they run on every push with no emulator at all.

Each rule is written to fail on the v1.3.51 source and pass on the fixed source; `--against DIR`
runs them over any checkout so that claim can be re-checked rather than trusted.

Errors (exit 1):

  overlay-in-shell      a full-screen overlay added to the shell's vertical LinearLayout. The shell
                        spends its height on a weighted screen host plus the tab bar, so a
                        MATCH_PARENT sibling is laid out *below* the tab bar and its buttons fall off
                        the display. This is why a first run could not be finished. (B1)
  overlay-must-scroll   the first-run tour has no ScrollView. Its page content is the part that grows
                        past the screen at a large font scale, so it is the part that has to scroll
                        while the buttons stay pinned. (B1)
  row-summary-misplaced a row helper that accepts a `summary` parameter but does not pass it to
                        settingRow's summary slot. The explanation then lands in the unweighted
                        trailing slot, the weighted title column is squeezed to a sliver and the row
                        grows to three or four lines. (B2)
  trailing-prose        a literal string longer than --max-trailing in settingRow's trailing slot.
                        That slot is for a current value: a theme name, a time, a date. (B2)
  small-touch-target    a minimum width or height under 48dp on a builder in Widgets.java that makes
                        its view clickable. 48dp is the platform's own minimum and what ui-gate.py
                        measures against a rendered dump. (B2 class)
  orientation-settled   the manifest declares no orientation while nothing handles a configuration
                        change and no -land resources exist, so rotation destroys an open sheet and
                        whatever was typed into it. Either support landscape or say it is not
                        supported.

Warnings (reported, not fatal):

  row-summary-long      a summary longer than --max-summary. Two lines under a title is normal;
                        four is a paragraph that belongs in the sheet the row opens.

Usage:
    tools/check-ui-layout.py [--root DIR] [--against DIR] [--max-trailing 40] [--max-summary 100]
                             [--quiet]

--against runs the rules over a second tree as well and requires the two results to differ, which is
how the rules are proven to describe the bug rather than the current code.
"""

import os
import re
import sys
import xml.etree.ElementTree as ET

APP_RELATIVE = os.path.join("app", "src", "main")

CALL = re.compile(r"\b([A-Za-z_][\w.]*)\s*\(")
METHOD = re.compile(
    r"\n[ \t]*(?:public|private|protected|static|final|synchronized|[ \t])*"
    r"[\w<>\[\], .?]+?[ \t]+(\w+)\s*\(([^)]*)\)[^;{]*\{")
DP_HEIGHT = re.compile(r"setMin(?:imum)?Height\(\s*(?:\w+)\.dp\(\s*(\d+)\s*\)\s*\)")
DP_WIDTH = re.compile(r"setMin(?:imum)?Width\(\s*(?:\w+)\.dp\(\s*(\d+)\s*\)\s*\)")
STRING_REF = re.compile(r"R\.string\.(\w+)")


def read(path):
    with open(path, "r", encoding="utf-8", errors="replace") as handle:
        return handle.read()


def java_files(root):
    base = os.path.join(root, APP_RELATIVE, "java")
    for directory, _, names in os.walk(base):
        for name in sorted(names):
            if name.endswith(".java"):
                yield os.path.join(directory, name)


def string_table(root):
    """Every en string resource, name to text, so a rule can measure what a row would display."""
    path = os.path.join(root, APP_RELATIVE, "res", "values", "strings.xml")
    table = {}
    if not os.path.exists(path):
        return table
    for node in ET.parse(path).getroot():
        if node.tag == "string" and node.get("name"):
            table[node.get("name")] = "".join(node.itertext())
    return table


def balanced(source, open_index):
    """Returns the index just past the bracket that closes the one at open_index."""
    depth = 0
    quote = None
    index = open_index
    while index < len(source):
        char = source[index]
        if quote:
            if char == "\\":
                index += 2
                continue
            if char == quote:
                quote = None
        elif char in "\"'":
            quote = char
        elif char in "([{":
            depth += 1
        elif char in ")]}":
            depth -= 1
            if depth == 0:
                return index + 1
        index += 1
    return len(source)


def calls(source, callee):
    """Yields (line, [args]) for every call of `callee`, splitting arguments at top level."""
    pattern = re.compile(r"\b" + re.escape(callee) + r"\s*\(")
    for match in pattern.finditer(source):
        open_index = match.end() - 1
        end = balanced(source, open_index)
        body = source[open_index + 1:end - 1]
        args = []
        depth = 0
        quote = None
        current = []
        for char in body:
            if quote:
                current.append(char)
                if char == quote:
                    quote = None
                continue
            if char in "\"'":
                quote = char
                current.append(char)
            elif char in "([{":
                depth += 1
                current.append(char)
            elif char in ")]}":
                depth -= 1
                current.append(char)
            elif char == "," and depth == 0:
                args.append("".join(current).strip())
                current = []
            else:
                current.append(char)
        if current:
            args.append("".join(current).strip())
        yield source[:match.start()].count("\n") + 1, [a for a in args if a != ""]


def methods(source):
    """Yields (name, parameter text, body text) for each brace-delimited method."""
    for match in METHOD.finditer(source):
        start = match.end() - 1
        end = balanced(source, start)
        yield match.group(1), match.group(2), source[start:end]


def literal_length(argument, strings):
    """The displayed length of a `s(R.string.x)` argument, or None when it is not a literal."""
    if "R.string." not in argument:
        return None
    found = STRING_REF.search(argument)
    if not found:
        return None
    text = strings.get(found.group(1))
    return None if text is None else len(text.strip())


class Report(object):
    def __init__(self):
        self.errors = []
        self.warnings = []

    def error(self, rule, path, line, message):
        self.errors.append((rule, path, line, message))

    def warn(self, rule, path, line, message):
        self.warnings.append((rule, path, line, message))


def relative(path, root):
    return os.path.relpath(path, root)


# --------------------------------------------------------------------------- rules

def rule_overlay_in_shell(source, path, root, report, strings):
    """A full-screen overlay must not be added to the shell's vertical LinearLayout."""
    for line, args in calls(source, "shell.addView"):
        joined = " ".join(args)
        if ".view()" in joined or "MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT" in joined:
            report.error("overlay-in-shell", relative(path, root), line,
                         "an overlay added to the shell is laid out below the tab bar, not over it; "
                         "add it to the FrameLayout content view instead")


def rule_overlay_must_scroll(source, path, root, report, strings):
    """The first-run tour has to scroll: it is the one screen a new user cannot skip past."""
    if os.path.basename(path) != "Onboarding.java":
        return
    if "ScrollView" not in source:
        report.error("overlay-must-scroll", relative(path, root), 1,
                     "the tour has no ScrollView, so a page taller than the screen clips its own "
                     "buttons at a large font scale")


def rule_row_summary_misplaced(source, path, root, report, strings):
    """A row helper that takes a summary must put it in the summary slot."""
    for name, params, body in methods(source):
        if not re.search(r"\bsummary\b", params):
            continue
        for line, args in calls(body, "settingRow"):
            if len(args) < 6:
                continue
            if "summary" not in args[4]:
                report.error("row-summary-misplaced", relative(path, root),
                             source[:source.find(body)].count("\n") + line,
                             "%s() takes a summary but passes %r to settingRow's summary slot; the "
                             "explanation lands in the trailing slot and squeezes the title"
                             % (name, args[4][:40]))


def rule_trailing_prose(source, path, root, report, strings, limit):
    """settingRow's trailing slot is for a short current value, never prose."""
    for line, args in calls(source, "settingRow"):
        if len(args) < 6:
            continue
        length = literal_length(args[5], strings)
        if length is not None and length > limit:
            report.error("trailing-prose", relative(path, root), line,
                         "a %d-character string in the trailing slot (limit %d): %s"
                         % (length, limit, args[5][:60]))


def rule_small_touch_target(source, path, root, report, strings):
    """Buttons built here are the app's tap targets; 48dp is the platform minimum."""
    if "Widgets.java" not in path:
        return
    for name, params, body in methods(source):
        # Not just the builders with "Button" in the name. That filter let choiceChip through at a
        # 40dp minimum, and the device gate found what this rule should have: seven call sites, and
        # the chips are the only way to pick a task template, a duration, a day boundary or a
        # recovery donor. A builder that makes its view clickable is a target whatever it is called.
        if "utton" not in name and "setClickable(true)" not in body:
            continue
        # setMinHeight and setMinimumHeight are set together, so report the method once per axis.
        for axis, pattern in (("height", DP_HEIGHT), ("width", DP_WIDTH)):
            smallest = [int(m.group(1)) for m in pattern.finditer(body)]
            if smallest and min(smallest) < 48:
                report.error("small-touch-target", relative(path, root),
                             source[:source.find(body)].count("\n") + 1,
                             "%s() sets a %ddp minimum %s, under the 48dp minimum"
                             % (name, min(smallest), axis))


def rule_row_summary_long(source, path, root, report, strings, limit):
    """A long summary is a paragraph, and a paragraph belongs in the sheet the row opens."""
    for callee, slot in (("settingRow", 4), ("switchRow", 3), ("valueRow", 3), ("row", 3)):
        for line, args in calls(source, callee):
            if len(args) <= slot:
                continue
            length = literal_length(args[slot], strings)
            if length is not None and length > limit:
                report.warn("row-summary-long", relative(path, root), line,
                            "%s() carries a %d-character summary (over %d)"
                            % (callee, length, limit))


def check_tree(root, max_trailing, max_summary):
    report = Report()
    strings = string_table(root)
    handles_config_change = False
    for path in java_files(root):
        source = read(path)
        if "onConfigurationChanged" in source:
            handles_config_change = True
        rule_overlay_in_shell(source, path, root, report, strings)
        rule_overlay_must_scroll(source, path, root, report, strings)
        rule_row_summary_misplaced(source, path, root, report, strings)
        rule_trailing_prose(source, path, root, report, strings, max_trailing)
        rule_small_touch_target(source, path, root, report, strings)
        rule_row_summary_long(source, path, root, report, strings, max_summary)
    rule_orientation_settled(root, report, handles_config_change)
    return report


def rule_orientation_settled(root, report, handles_config_change):
    """Rotation is either supported on purpose or declared unsupported; it cannot be left to chance.

    An activity with no screenOrientation is recreated by a rotation. A Sheet is a dialog window, so
    it dies with the activity and takes the text the user was typing with it - every form in this app
    is a sheet - and the first-run tour restarts at page one because its page counter lives in the
    view. Locking the orientation is one attribute; laying out and auditing a landscape nobody asked
    for is not, and silently doing neither is how a build ships that has never been rotated.
    """
    manifest = os.path.join(root, APP_RELATIVE, "AndroidManifest.xml")
    if not os.path.exists(manifest):
        return
    text = read(manifest)
    if "android:screenOrientation" in text or handles_config_change:
        return
    res = os.path.join(root, APP_RELATIVE, "res")
    if os.path.isdir(res) and any(name.endswith("-land") for name in os.listdir(res)):
        return
    line = text.count("\n", 0, text.find("<activity")) + 1 if "<activity" in text else 1
    report.error("orientation-settled", relative(manifest, root), line,
                 "no android:screenOrientation, no onConfigurationChanged anywhere and no -land "
                 "resource directory: a rotation recreates the activity, dismisses any open sheet and "
                 "discards what was typed into it, for a landscape that was never laid out or audited")


def print_report(report, title):
    print("%s: %d error(s), %d warning(s)" % (title, len(report.errors), len(report.warnings)))
    for rule, path, line, message in sorted(report.errors):
        print("  ERROR   %s %s:%d  %s" % (rule, path, line, message))
    for rule, path, line, message in sorted(report.warnings):
        print("  warning %s %s:%d  %s" % (rule, path, line, message))


def main(argv):
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    against = None
    max_trailing = 40
    max_summary = 100
    quiet = "--quiet" in argv
    for index, arg in enumerate(argv):
        if arg == "--root" and index + 1 < len(argv):
            root = argv[index + 1]
        if arg == "--against" and index + 1 < len(argv):
            against = argv[index + 1]
        if arg == "--max-trailing" and index + 1 < len(argv):
            max_trailing = int(argv[index + 1])
        if arg == "--max-summary" and index + 1 < len(argv):
            max_summary = int(argv[index + 1])

    if not os.path.isdir(os.path.join(root, APP_RELATIVE)):
        print("check-ui-layout: no app sources under %s" % root)
        return 2

    report = check_tree(root, max_trailing, max_summary)
    if not quiet:
        print_report(report, "layout rules over %s" % root)

    if against:
        if not os.path.isdir(os.path.join(against, APP_RELATIVE)):
            print("check-ui-layout: no app sources under %s" % against)
            return 2
        old = check_tree(against, max_trailing, max_summary)
        print_report(old, "layout rules over %s" % against)
        if not old.errors:
            print("\nthe comparison tree has no errors, so these rules prove nothing about the bug")
            return 1
        if report.errors:
            print("\nthe current tree still has errors; the comparison tree has %d" % len(old.errors))
            return 1
        print("\nrules flag the comparison tree (%d error(s)) and pass the current one"
              % len(old.errors))

    if report.errors:
        return 1
    if not quiet:
        print("layout rules passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
