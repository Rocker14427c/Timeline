#!/usr/bin/env python3
"""Finds a node in a uiautomator dump and prints its centre, so a shell script can tap it.

`adb shell input tap` needs coordinates, and the only honest way to get them is from the hierarchy
the device actually laid out - not from a hardcoded guess, which is how a test passes on one screen
size and taps the wrong thing on another.

Usage:
    tools/ui-find.py DUMP.xml TEXT [--contains] [--clickable] [--nth N] [--index]

Prints "<x> <y>" for the matching node, or nothing and exit status 1 when there is no match. With
--index it prints the zero-based position of the match among its siblings instead, which is what a
caller needs when it wants the third task row rather than a row with a particular label.

TEXT is matched against the node's text and then its content-desc, exactly, unless --contains is
given. --clickable walks up to the nearest clickable ancestor, because a label is usually not itself
the thing that handles the tap: the row around it is. The coordinate printed is the centre of the part
of that ancestor which is actually on screen, and a match with none of it on screen produces no
coordinate at all, because there is nothing to tap.
"""

import re
import sys
import xml.etree.ElementTree as ET

BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


def rect_of(node, attribute):
    match = BOUNDS.search(node.get(attribute) or "")
    if not match:
        return None
    left, top, right, bottom = (int(g) for g in match.groups())
    if right <= left or bottom <= top:
        return None
    return (left, top, right, bottom)


def tappable_box(node):
    """The rectangle to tap, or None when tapping this node would not tap it.

    A dump from the app carries two rectangles per node: its own bounds, and the part of them left
    after every ancestor has clipped it. Tapping the centre of the first is how a search for
    "Accent colour" once tapped the bottom navigation instead of the row: the row had been scrolled
    halfway out of its viewport, so its own centre was over the nav bar while the sliver still on
    screen was somewhere else. The second rectangle is the part the user can see and therefore the
    part that receives the touch. A dump without it - anything from uiautomator - falls back to the
    node's own bounds, which is all such a dump has.
    """
    if node.get("visible-bounds") is None:
        return rect_of(node, "bounds")
    return rect_of(node, "visible-bounds")


def label_of(node):
    return (node.get("text") or "", node.get("content-desc") or "")


def matches(node, text, contains):
    node_text, node_desc = label_of(node)
    if contains:
        return text in node_text or text in node_desc
    return text == node_text or text == node_desc


def clickable(node):
    return node.get("clickable") == "true" or node.get("long-clickable") == "true"


def main(argv):
    args = [a for a in argv[1:]]
    if len(args) < 2:
        print(__doc__)
        return 2
    path, text = args[0], args[1]
    contains = "--contains" in args
    want_clickable = "--clickable" in args
    index_mode = "--index" in args
    nth = 0
    if "--nth" in args:
        nth = int(args[args.index("--nth") + 1])

    try:
        root = ET.parse(path).getroot()
    except (OSError, ET.ParseError) as error:
        sys.stderr.write("ui-find: cannot read %s: %s\n" % (path, error))
        return 2

    # Parent map, because walking up to the clickable ancestor needs it and ElementTree does not
    # keep parent links.
    parents = {child: parent for parent in root.iter() for child in parent}

    found = 0
    hidden = 0
    for node in root.iter("node"):
        if not matches(node, text, contains):
            continue
        target = node
        if want_clickable:
            while target is not None and not clickable(target):
                target = parents.get(target)
            if target is None:
                continue
        box = tappable_box(target)
        if box is None:
            # Matched, but nothing of it is on screen: there is no coordinate that would tap it. Keep
            # looking rather than returning a point that lands on whatever is drawn over it.
            hidden += 1
            continue
        if index_mode:
            print(found)
            return 0
        if found == nth:
            left, top, right, bottom = box
            print("%d %d" % ((left + right) // 2, (top + bottom) // 2))
            return 0
        found += 1
    if hidden:
        sys.stderr.write("ui-find: %r matched %d node(s) with nothing of them on screen\n"
                         % (text, hidden))
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
