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
the thing that handles the tap: the row around it is.
"""

import re
import sys
import xml.etree.ElementTree as ET

BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


def bounds_of(node):
    match = BOUNDS.search(node.get("bounds") or "")
    if not match:
        return None
    left, top, right, bottom = (int(g) for g in match.groups())
    if right <= left or bottom <= top:
        return None
    return (left, top, right, bottom)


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
    for node in root.iter("node"):
        if not matches(node, text, contains):
            continue
        target = node
        if want_clickable:
            while target is not None and not clickable(target):
                target = parents.get(target)
            if target is None:
                continue
        if index_mode:
            print(found)
            return 0
        if found == nth:
            box = bounds_of(target)
            if box is None:
                sys.stderr.write("ui-find: matched %r but it has no area\n" % text)
                return 1
            left, top, right, bottom = box
            print("%d %d" % ((left + right) // 2, (top + bottom) // 2))
            return 0
        found += 1
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
