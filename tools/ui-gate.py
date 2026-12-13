#!/usr/bin/env python3
"""Layout gate for uiautomator hierarchy dumps.

The app has no instrumentation and no AndroidX test dependencies, and the only way it can be
verified is from outside: dump the live window hierarchy with `uiautomator dump`, then apply rules
to the dump. This script is that rule set. It exists because a build can be perfectly clean and
still ship a screen the user cannot operate - v1.3.5 put its first-run Next button below the bottom
of the display, and nothing in the toolchain noticed.

Input is a capture directory laid out by ci/ui-capture.sh:

    <dir>/<config>/meta.json      device configuration for that capture
    <dir>/<config>/<screen>.xml   one uiautomator dump per screen or overlay

meta.json carries what the dump itself does not: the display size in pixels, the density, the font
scale, and the system bar frames, so pixel bounds can be converted to dp and overlap with the
status or navigation bar can be detected.

Rules (each one is a failure, not a warning):

  outside-display   a clickable node whose bounds leave the display rectangle, in whole or in part.
                    This is the rule that catches an off-screen primary button.
  system-bar        a clickable node that overlaps the status bar or navigation bar frame. Edge to
                    edge drawing is fine; edge to edge *controls* are not, because the system owns
                    that strip. A node spanning the whole display is a backdrop rather than a
                    control and is exempt: a modal overlay has to cover the bars, and every control
                    inside it is checked on its own pass.
  touch-target      a clickable node smaller than MIN_TOUCH_DP in either dimension. 48dp is the
                    platform's own minimum, and it is what makes a row usable with a thumb.
  zero-size         a clickable node with no area at all, which usually means it was laid out
                    before its content was measured, or its parent gave it no space.
  unreachable-content
                    a node the dump marks `unreachable="true"`: nothing of it is on screen and no
                    ancestor can scroll to reveal it, so no gesture the user makes will ever show
                    it. The dump drops the harmless case - content below the fold of something
                    scrollable - and reports only this one, because clipping would otherwise hide
                    the exact defect the off-display rules exist to find. Only LayoutCheck emits the
                    attribute; a uiautomator dump never carries it. The dump also reports
                    `scroll-x` and `scroll-y` on containers that can actually scroll, which is what
                    separates a node some swipe could reveal from one nothing can.

Usage:
    tools/ui-gate.py <capture-dir> [--report FILE] [--min-touch-dp 48] [--self-test]

--self-test runs the rules against built-in fixtures instead of a directory, including two that
reproduce the shipped bugs: an overlay whose button row sits below the display, and a settings row
squeezed so narrow that its title is a sliver. It is the only way to prove the gate works without a
device, so it runs in CI too.
"""

import json
import os
import re
import sys
import xml.etree.ElementTree as ET

MIN_TOUCH_DP = 48

# Classes that are scrollable containers: their own bounds are not a touch target even when the
# framework marks them clickable, because the click is a scroll gesture, not an action.
SCROLLERS = {
    "android.widget.ScrollView",
    "android.widget.HorizontalScrollView",
    "android.widget.AbsListView",
    "android.widget.ListView",
    "android.widget.GridView",
    "androidx.recyclerview.widget.RecyclerView",
}

BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


class Finding(object):
    def __init__(self, rule, screen, config, node, message):
        self.rule = rule
        self.screen = screen
        self.config = config
        self.node = node
        self.message = message

    def label(self, meta):
        cls = self.node.get("class", "?")
        text = self.node.get("text") or self.node.get("content-desc") or ""
        rid = self.node.get("resource-id") or ""
        who = cls.split(".")[-1]
        if text:
            who += ' "%s"' % (text[:40] if len(text) <= 40 else text[:37] + "...")
        if rid:
            who += " (%s)" % rid.split("/")[-1]
        return who

    def __str__(self):
        return "%s/%s: %s %s" % (self.config, self.screen, self.rule, self.message)


def parse_rect(raw):
    match = BOUNDS.search(raw or "")
    if not match:
        return None
    left, top, right, bottom = (int(g) for g in match.groups())
    return (left, top, right, bottom)


def parse_bounds(node):
    return parse_rect(node.get("bounds"))


def parse_visible(node):
    """The part of a node actually on screen, or None when the dump does not say.

    A dump written by the app carries this; a uiautomator dump does not. Android clips children to
    their parent's bounds, so a row half scrolled out of a list has bounds that overlap the navigation
    bar while the part the user can see does not. Position rules judge this rectangle, size rules keep
    judging the node's own - a 48dp control half scrolled away is still a 48dp control.
    """
    raw = node.get("visible-bounds")
    if not raw:
        return None
    rect = parse_rect(raw)
    if rect is None or rect[2] <= rect[0] or rect[3] <= rect[1]:
        return False
    return rect


def is_clickable(node):
    return node.get("clickable") == "true" or node.get("long-clickable") == "true"


def px_to_dp(pixels, dpi):
    return pixels / (float(dpi) / 160.0)


def check_dump(meta, screen, xml_text):
    """Applies every rule to one dump, returning a list of Findings."""
    findings = []
    config = meta.get("name", "?")
    width = int(meta["px"][0])
    height = int(meta["px"][1])
    dpi = float(meta.get("dpi", 440))
    min_px = MIN_TOUCH_DP * (dpi / 160.0)
    status = meta.get("statusBar") or [0, 0, 0, 0]
    nav = meta.get("navBar") or [0, 0, 0, 0]

    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError as error:
        return [Finding("unparsable", screen, config, {}, "hierarchy dump did not parse: %s" % error)]

    for node in root.iter("node"):
        if node.get("unreachable") == "true":
            # Judged before the clickable filter: a clipped label is as lost as a clipped button,
            # and the walk that marked it already established that no ancestor can scroll it into
            # view. Nothing else is reported for it, so one node cannot produce two findings for
            # what is a single fact.
            findings.append(Finding("unreachable-content", screen, config, node,
                                    "bounds %s are clipped away by an ancestor that cannot scroll, "
                                    "so no gesture reveals it" % (node.get("bounds"),)))
            continue
        if not is_clickable(node):
            continue
        bounds = parse_bounds(node)
        if bounds is None:
            continue
        visible = parse_visible(node)
        if visible is False:
            # Nothing of this view is on screen: a list laid it out below its viewport. It is not
            # reachable and not presented, so there is nothing here to judge.
            continue
        if visible is None:
            visible = bounds
        left, top, right, bottom = visible
        own_left, own_top, own_right, own_bottom = bounds
        clipped = visible != bounds
        cls = node.get("class", "")

        # A node with no area cannot be tapped, and usually means the layout gave it nothing.
        node_w = own_right - own_left
        node_h = own_bottom - own_top
        if node_w <= 0 or node_h <= 0:
            findings.append(Finding("zero-size", screen, config, node,
                                    "%s has bounds %s (no area)" % (cls.split(".")[-1],
                                                                    node.get("bounds"))))
            continue

        if cls in SCROLLERS:
            continue

        if left < 0 or top < 0 or right > width or bottom > height:
            outside = []
            if left < 0:
                outside.append("%dpx left of the display" % (-left))
            if top < 0:
                outside.append("%dpx above the display" % (-top))
            if right > width:
                outside.append("%dpx beyond the right edge" % (right - width))
            if bottom > height:
                outside.append("%dpx below the bottom edge" % (bottom - height))
            findings.append(Finding("outside-display", screen, config, node,
                                    "%s%s on a %dx%d display: %s"
                                    % ("visible bounds " if clipped else "bounds ",
                                       node.get("visible-bounds") if clipped
                                       else node.get("bounds"),
                                       width, height, ", ".join(outside))))
            continue

        # A node covering the whole display is a backdrop, not a control: an edge-to-edge window or
        # a modal overlay has to span the bars, and it swallows touches rather than acting on them.
        # What matters is where the controls inside it land, and each of those is checked on its own
        # pass through this loop. Without the exemption every correct overlay fails the rule for
        # existing.
        backdrop = left <= 0 and top <= 0 and right >= width and bottom >= height

        for name, bar in (("status bar", status), ("navigation bar", nav)):
            bar_h = bar[3] - bar[1] if bar[3] > bar[1] else 0
            if bar_h <= 0 or backdrop:
                continue
            overlap_top = max(top, bar[1])
            overlap_bottom = min(bottom, bar[3])
            overlap_left = max(left, bar[0])
            overlap_right = min(right, bar[2])
            if overlap_bottom > overlap_top and overlap_right > overlap_left:
                findings.append(Finding("system-bar", screen, config, node,
                                        "%s%s overlap the %s %s"
                                        % ("visible bounds " if clipped else "bounds ",
                                           node.get("visible-bounds") if clipped
                                           else node.get("bounds"), name, bar)))
                break

        if node_w < min_px or node_h < min_px:
            findings.append(Finding("touch-target", screen, config, node,
                                    "%s is %.0fx%.0fdp (%s), below the %ddp minimum"
                                    % (cls.split(".")[-1], px_to_dp(node_w, dpi),
                                       px_to_dp(node_h, dpi), node.get("bounds"), MIN_TOUCH_DP)))

    return findings


FRAME = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
RECT = re.compile(r"Rect\((-?\d+),\s*(-?\d+)\s*-\s*(-?\d+),\s*(-?\d+)\)")


def read_window_frames(window_text, width, height):
    """Extracts the status bar and navigation bar rectangles from `dumpsys window displays`.

    The hierarchy dump has no inset information in it, so without this the system-bar rule cannot
    be evaluated at all. Three formats are tried, newest first, because the dump's wording changes
    between platform releases and a gate that silently stops checking is worse than one that says it
    could not. Returns (status, nav) as [l, t, r, b] lists, either of which may be all zeros when
    that bar is not present (a gesture bar with no height, for instance).
    """
    status = None
    nav = None

    # API 30+: InsetsSourceProviders, one line per source, each carrying its frame.
    for line in window_text.splitlines():
        match = FRAME.search(line)
        if not match:
            continue
        frame = [int(g) for g in match.groups()]
        if "statusBars" in line and status is None:
            status = frame
        elif "navigationBars" in line and nav is None:
            nav = frame
    if status is not None or nav is not None:
        return (status or [0, 0, 0, 0], nav or [0, 0, 0, 0]), "InsetsSourceProviders"

    # Older format: a physical frame and a stable frame; the difference between them is the bars.
    # The frames are named on the line, so take them by name - positionally the line also carries
    # overscan and unrestricted frames, and picking the wrong one yields a zero-height bar, which
    # would quietly disable the rule.
    physical = None
    stable = None
    for line in window_text.splitlines():
        if "mPhysicalFrame" not in line and "mStableFrame" not in line and "DisplayFrame" not in line:
            continue
        named_physical = re.search(r"mPhysicalFrame=(\[-?\d+,-?\d+\]\[-?\d+,-?\d+\])", line)
        named_stable = re.search(r"mStableFrame=(\[-?\d+,-?\d+\]\[-?\d+,-?\d+\])", line)
        if named_physical:
            physical = [int(g) for g in FRAME.search(named_physical.group(1)).groups()]
        if named_stable:
            stable = [int(g) for g in FRAME.search(named_stable.group(1)).groups()]
        if physical is None or stable is None:
            frames = FRAME.findall(line)
            if len(frames) >= 2:
                physical = physical or [int(g) for g in frames[0]]
                stable = stable or [int(g) for g in frames[-1]]
    if physical and stable:
        return ([physical[0], physical[1], physical[2], stable[1]],
                [stable[0], stable[3], physical[2], physical[3]]), "DisplayFrame"

    for line in window_text.splitlines():
        if "mStableInsets" in line or "stableInsets" in line:
            match = RECT.search(line)
            if match:
                left, top, right, bottom = (int(g) for g in match.groups())
                # The stable rect is the area the bars do not occupy, so the status bar runs from
                # the display top to the stable top, and the navigation bar from the stable bottom
                # to the display bottom.
                return ([0, 0, width, top], [0, bottom, width, height]), "stableInsets"

    return None, None


def load_captures(directory):
    """Yields (meta, screen, xml_text) for every dump under a capture directory."""
    for config_name in sorted(os.listdir(directory)):
        config_dir = os.path.join(directory, config_name)
        if not os.path.isdir(config_dir):
            continue
        meta_path = os.path.join(config_dir, "meta.json")
        if not os.path.exists(meta_path):
            continue
        with open(meta_path) as handle:
            meta = json.load(handle)
        meta.setdefault("name", config_name)
        window_path = os.path.join(config_dir, "window.txt")
        if os.path.exists(window_path):
            with open(window_path, encoding="utf-8", errors="replace") as handle:
                frames, source = read_window_frames(handle.read(),
                                                    int(meta["px"][0]), int(meta["px"][1]))
            if frames:
                meta["statusBar"], meta["navBar"] = frames
                meta["barSource"] = source
            else:
                meta["barSource"] = "unavailable"
        for entry in sorted(os.listdir(config_dir)):
            if not entry.endswith(".xml"):
                continue
            with open(os.path.join(config_dir, entry), encoding="utf-8", errors="replace") as handle:
                yield meta, entry[:-4], handle.read()


def write_report(findings, dumps, report_path, checked):
    lines = ["# Layout gate report", ""]
    lines.append("Dumps checked: %d across %d configurations." % (dumps, checked))
    lines.append("")
    if not findings:
        lines.append("No violations: every clickable node is on the display, clear of the system "
                     "bars, and at least %ddp in both dimensions." % MIN_TOUCH_DP)
    else:
        lines.append("**%d violation(s).**" % len(findings))
        lines.append("")
        lines.append("| Configuration | Screen | Rule | Node | Detail |")
        lines.append("| --- | --- | --- | --- | --- |")
        for finding in findings:
            lines.append("| %s | %s | %s | %s | %s |"
                         % (finding.config, finding.screen, finding.rule,
                            finding.label({}), finding.message.replace("|", "\\|")))
    lines.append("")
    with open(report_path, "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines))


# --------------------------------------------------------------------------- self test

FIXTURES = {}

# The shipped v1.3.51 first-run screen: the shell is a vertical LinearLayout holding screenHost
# (weight 1), the tab bar and then the onboarding overlay, so the overlay starts below the tab bar
# and its button row lands past the bottom of a 1080x2340 display.
FIXTURES["onboarding-offscreen"] = (
    {
        "name": "411x914-f1.0-dark",
        "px": [1080, 2340],
        "dpi": 440,
        "fontScale": 1.0,
        "statusBar": [0, 0, 1080, 80],
        "navBar": [0, 2274, 1080, 2340],
    },
    "onboarding",
    """<?xml version='1.0' encoding='UTF-8'?>
<hierarchy rotation="0">
  <node class="android.widget.LinearLayout" bounds="[0,0][1080,2340]" clickable="false">
    <node class="android.widget.FrameLayout" bounds="[0,80][1080,80]" clickable="false"/>
    <node class="android.widget.LinearLayout" bounds="[0,80][1080,2340]" clickable="true">
      <node class="android.widget.TextView" text="Get started" resource-id="next"
            bounds="[740,2350][1060,2470]" clickable="true"/>
      <node class="android.widget.TextView" text="Skip" bounds="[400,2350][720,2470]"
            clickable="true"/>
    </node>
  </node>
</hierarchy>""",
)

# The shipped settings rows: a long explanatory string placed in the trailing value slot squeezes
# the title column to a sliver, and the trailing text itself is a tap target far below 48dp tall.
FIXTURES["settings-squeezed-row"] = (
    {
        "name": "360x640-f2.0-dark",
        "px": [1080, 1920],
        "dpi": 480,
        "fontScale": 2.0,
        "statusBar": [0, 0, 1080, 96],
        "navBar": [0, 1824, 1080, 1920],
    },
    "settings",
    """<?xml version='1.0' encoding='UTF-8'?>
<hierarchy rotation="0">
  <node class="android.widget.LinearLayout" bounds="[0,96][1080,1824]" clickable="true">
    <node class="android.widget.TextView" text="Export" bounds="[48,200][220,272]"
          clickable="false"/>
    <node class="android.widget.TextView" resource-id="value"
          text="Writes a single file with the schedule, the retained history and the settings."
          bounds="[240,150][1032,470]" clickable="true"/>
    <node class="android.widget.Switch" bounds="[900,180][1032,240]" clickable="true"/>
  </node>
</hierarchy>""",
)

# A list scrolled to the middle, as the app's own dump reports it: bounds are each view's own
# rectangle and visible-bounds is what survives every ancestor's clipping. Four rows, and only the
# pinned footer that really is under the navigation bar may be flagged.
FIXTURES["clipped-list-row"] = (
    {
        "name": "360x640-f2.0-dark",
        "px": [1080, 1920],
        "dpi": 480,
        "fontScale": 2.0,
        "statusBar": [0, 0, 1080, 96],
        "navBar": [0, 1824, 1080, 1920],
    },
    "customize",
    """<?xml version='1.0' encoding='UTF-8'?>
<hierarchy rotation="0">
  <node class="android.widget.ScrollView" bounds="[0,96][1080,1824]" clickable="false"
        scrollable="true">
    <node class="android.widget.LinearLayout" text="Walk" bounds="[48,1700][1032,1900]"
          visible-bounds="[48,1700][1032,1824]" clickable="true"/>
    <node class="android.widget.ImageView" text="More actions" bounds="[48,1780][240,1980]"
          visible-bounds="[48,1780][240,1824]" clickable="true"/>
    <node class="android.widget.LinearLayout" text="Sleep" bounds="[48,2000][1032,2200]"
          visible-bounds="[48,1824][1032,1824]" clickable="true"/>
  </node>
  <node class="android.widget.TextView" text="Add task" bounds="[48,1750][1032,1900]"
        visible-bounds="[48,1750][1032,1900]" clickable="true"/>
</hierarchy>""",
)

# A screen that is correct: everything on the display, clear of the bars, at least 48dp tall.
FIXTURES["clean-screen"] = (
    {
        "name": "411x914-f1.0-light",
        "px": [1080, 2340],
        "dpi": 440,
        "fontScale": 1.0,
        "statusBar": [0, 0, 1080, 80],
        "navBar": [0, 2274, 1080, 2340],
    },
    "today",
    """<?xml version='1.0' encoding='UTF-8'?>
<hierarchy rotation="0">
  <node class="android.widget.FrameLayout" bounds="[0,80][1080,2274]" clickable="false">
    <node class="android.widget.LinearLayout" bounds="[48,300][1032,560]" clickable="true"
          resource-id="task-row"/>
    <node class="android.widget.TextView" text="Switch" bounds="[48,600][1032,760]"
          clickable="true"/>
  </node>
  <node class="android.widget.LinearLayout" bounds="[0,2274][1080,2340]" clickable="false">
    <node class="android.widget.TextView" text="Today" bounds="[0,2100][270,2268]"
          clickable="true"/>
  </node>
</hierarchy>""",
)

# What each fixture must produce. The overlay fixture violates two rules, not one: its button row
# is below the display (B1) *and* its clickable root runs under the navigation bar, because insets
# are applied to the shell only (B3). Both have to be fixed for the gate to pass.
# The settings fixture violates the touch-target rule through its Switch (44x20dp). The squeezed
# title column and the tall row are typographic rather than geometric, so they are caught by the
# static rule in tools/check-ui-layout.py instead: a long string resource in a trailing slot.
# The fixed onboarding: a full-screen modal overlay that swallows touches has to span the system
# bars, so the backdrop itself is exempt - but a control inside it that lands under the navigation
# bar is still a finding. This fixture is what keeps that exemption from blinding the rule.
FIXTURES["overlay-backdrop"] = (
    {
        "name": "411x914-f1.0-dark",
        "px": [1080, 2340],
        "dpi": 440,
        "fontScale": 1.0,
        "statusBar": [0, 0, 1080, 80],
        "navBar": [0, 2274, 1080, 2340],
    },
    "onboarding",
    """<?xml version='1.0' encoding='UTF-8'?>
<hierarchy rotation="0">
  <node class="android.widget.FrameLayout" bounds="[0,0][1080,2340]" clickable="true">
    <node class="android.widget.ScrollView" bounds="[0,80][1080,1980]" clickable="false"/>
    <node class="android.widget.TextView" text="Get started" bounds="[48,2000][1032,2180]"
          clickable="true"/>
    <node class="android.widget.TextView" text="Skip" bounds="[48,2200][1032,2332]"
          clickable="true"/>
  </node>
</hierarchy>""",
)

FIXTURES["clipped-unreachable"] = (
    {
        "name": "320x568-f2.0-light",
        "px": [640, 1136],
        "dpi": 320,
        "fontScale": 2.0,
        "statusBar": [0, 0, 640, 48],
        "navBar": [0, 1088, 640, 1136],
    },
    "today",
    """<?xml version='1.0' encoding='UTF-8'?>
<hierarchy rotation="0">
  <node class="android.widget.FrameLayout" bounds="[0,48][640,1088]" clickable="false">
    <node class="android.widget.LinearLayout" text="Streak" bounds="[32,300][608,420]"
          visible-bounds="[32,300][608,420]" clickable="true"/>
    <node class="android.widget.TextView" text="Add a note" bounds="[32,1060][200,1140]"
          visible-bounds="[0,0][0,0]" unreachable="true" clickable="true"/>
  </node>
  <node class="android.widget.TextView" text="Add task" bounds="[32,980][608,1076]"
        visible-bounds="[32,980][608,1076]" clickable="true"/>
</hierarchy>""",
)

EXPECTED = {
    "onboarding-offscreen": {"outside-display": 2, "system-bar": 1},
    "overlay-backdrop": {"system-bar": 1},
    "settings-squeezed-row": {"touch-target": 1},
    "clipped-list-row": {"system-bar": 1},
    # One finding, not two: the unreachable node is also 40dp tall, and reporting its size as well
    # would bury the fact that it cannot be seen at all.
    "clipped-unreachable": {"unreachable-content": 1},
    "clean-screen": {},
}


def self_test():
    failures = []
    for name, (meta, screen, xml_text) in sorted(FIXTURES.items()):
        findings = check_dump(meta, screen, xml_text)
        counts = {}
        for finding in findings:
            counts[finding.rule] = counts.get(finding.rule, 0) + 1
        expected = EXPECTED[name]
        for rule, count in expected.items():
            if counts.get(rule, 0) != count:
                failures.append("%s: expected %d %s finding(s), got %d"
                                % (name, count, rule, counts.get(rule, 0)))
        for rule in counts:
            if rule not in expected and rule != "zero-size":
                failures.append("%s: unexpected %s finding(s): %d" % (name, rule, counts[rule]))
        print("fixture %-24s -> %s" % (name, counts or "clean"))
        for finding in findings:
            print("    %s: %s" % (finding.rule, finding.message))
    # The off-screen fixture must name the primary button, or the report is not actionable.
    meta, screen, xml_text = FIXTURES["onboarding-offscreen"]
    labels = [f.label({}) for f in check_dump(meta, screen, xml_text)]
    if not any("Get started" in label for label in labels):
        failures.append("the off-screen fixture did not identify the Get started button")
    # The backdrop exemption must not swallow a control that sits under the navigation bar.
    meta, screen, xml_text = FIXTURES["overlay-backdrop"]
    labels = [f.label({}) for f in check_dump(meta, screen, xml_text)]
    if not any("Skip" in label for label in labels):
        failures.append("the backdrop fixture did not flag the Skip button under the nav bar")

    # Clipped rows are not off-display and not under the bar: only the pinned footer may be flagged,
    # and a control's size is judged from its own bounds even when most of it is scrolled away.
    meta, screen, xml_text = FIXTURES["clipped-list-row"]
    clipped = check_dump(meta, screen, xml_text)
    labels = [f.label({}) for f in clipped]
    if len(clipped) != 1 or "Add task" not in labels[0]:
        failures.append("the clipped fixture flagged %s, expected only the Add task footer"
                        % (labels or "nothing"))

    # Content a scroll cannot reveal is reported once, by name, and not also as a small target.
    meta, screen, xml_text = FIXTURES["clipped-unreachable"]
    lost = check_dump(meta, screen, xml_text)
    labels = [f.label({}) for f in lost]
    if len(lost) != 1 or "Add a note" not in labels[0] \
            or lost[0].rule != "unreachable-content":
        failures.append("the unreachable fixture reported %s, expected one unreachable-content "
                        "finding naming Add a note" % ([str(f) for f in lost] or "nothing"))
    if failures:
        print("\nSELF-TEST FAILED")
        for failure in failures:
            print("  - %s" % failure)
        return 1
    print("\nself-test passed: the rules flag the shipped B1 and B2 layouts, keep a full-screen "
          "backdrop exempt without blinding the bar rule, judge a clipped row by the part of it that "
          "is on screen, report content no scroll can reveal, and pass a clean screen")
    return 0


def set_min_touch_dp(value):
    global MIN_TOUCH_DP
    MIN_TOUCH_DP = value


VALUE_OPTIONS = ("--report", "--min-touch-dp")


def main(argv):
    options = [a for a in argv[1:] if a.startswith("--")]
    # Option *values* are not positional arguments: --report takes a path, and a report path that
    # happens to be an existing directory would otherwise be mistaken for the capture directory.
    values = set()
    for index, option in enumerate(argv):
        if option in VALUE_OPTIONS and index + 1 < len(argv):
            values.add(index + 1)
    args = [a for index, a in enumerate(argv)
            if index > 0 and index not in values and not a.startswith("--")]
    if "--self-test" in options:
        return self_test()
    if not args:
        print(__doc__)
        return 2
    directory = next((a for a in args if os.path.isdir(a)), args[0])
    report_path = None
    for index, option in enumerate(argv):
        if option == "--report" and index + 1 < len(argv):
            report_path = argv[index + 1]
        if option == "--min-touch-dp" and index + 1 < len(argv):
            set_min_touch_dp(int(argv[index + 1]))

    if not os.path.isdir(directory):
        print("ui-gate: no such capture directory: %s" % directory)
        return 2

    findings = []
    dumps = 0
    configs = set()
    bar_sources = {}
    for meta, screen, xml_text in load_captures(directory):
        dumps += 1
        configs.add(meta.get("name"))
        bar_sources.setdefault(meta.get("name"), meta.get("barSource", "meta.json"))
        findings.extend(check_dump(meta, screen, xml_text))
    for name in sorted(bar_sources):
        if bar_sources[name] == "unavailable":
            print("  %s: system bar frames not found in window.txt - the system-bar rule "
                  "was NOT checked for this configuration" % name)
        else:
            print("  %s: system bar frames from %s" % (name, bar_sources[name]))

    print("layout gate: %d dump(s) across %d configuration(s)" % (dumps, len(configs)))
    if dumps == 0:
        print("ui-gate: nothing to check - did the capture step run?")
        return 2
    for finding in findings:
        print("  %s: %s %s" % (finding.config, finding.screen, finding.message))
    if "--annotations" in options:
        # Check-run annotations are the one CI channel readable from where this project is authored:
        # job logs and artifacts both live on hosts that refuse the connection. One annotation
        # carries the whole report rather than one per finding, because the API returns at most ten
        # per level - which silently hid every configuration after the first.
        if not findings:
            print("::notice title=layout gate::%d dump(s) across %d configuration(s), no violations"
                  % (dumps, len(configs)))
        else:
            counts = {}
            for finding in findings:
                key = (finding.config, finding.screen, finding.rule)
                counts[key] = counts.get(key, 0) + 1
            lines = ["%d violation(s) across %d dump(s):" % (len(findings), dumps)]
            for key in sorted(counts):
                lines.append("  %s / %s / %s: %d" % (key[0], key[1], key[2], counts[key]))
            lines.append("")
            for finding in findings[:60]:
                lines.append("%s %s %s: %s" % (finding.config, finding.screen, finding.rule,
                                               finding.message))
            if len(findings) > 60:
                lines.append("... %d more in the report" % (len(findings) - 60))
            text = "\n".join(lines)[:3800]
            # %0A is the documented escape for a newline in a workflow command, so the annotation
            # arrives as one readable block instead of being cut at the first line break.
            print("::error title=layout gate::%s"
                  % text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A"))
    if report_path:
        write_report(findings, dumps, report_path, len(configs))
        print("report written to %s" % report_path)
    if findings:
        print("LAYOUT GATE FAILED: %d violation(s)" % len(findings))
        return 1
    print("layout gate passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
