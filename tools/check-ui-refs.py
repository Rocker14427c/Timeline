#!/usr/bin/env python3
"""Static reference checker for the UI layer.

The offline sandbox has no JDK, so the CI build is the only compiler. Each CI round trip costs
minutes, and the usual failure is a resource key that was renamed in one place only. This script
catches that class of error locally:

  * every ``R.string/x``, ``R.drawable/y``, ``R.style/z``, ``R.array/a``, ``R.attr/b``,
    ``R.id/c``, ``R.layout/l``, ``R.anim/m``, ``R.color/n``, ``R.xml/p`` reference in
    ``app/src/main/java`` must exist in ``app/src/main/res`` (framework ``android.R.*`` and
    generated ids in layouts are resolved separately);
  * every ``%n$s``/``%n$d`` placeholder count in ``values/strings.xml`` must match
    ``values-hi/strings.xml``;
  * every key in the English catalogue must exist in Hindi and vice versa;
  * every ``@string/``, ``@color/``, ``@drawable/``, ``@style/``, ``@dimen/`` reference inside
    ``res/`` must resolve;
  * duplicate resource names are reported.

Exit status is non-zero when anything is missing, so it can gate a commit.
"""
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, 'app/src/main/res')
JAVA = os.path.join(ROOT, 'app/src/main/java')

TYPES = ['string', 'drawable', 'style', 'array', 'attr', 'id', 'layout', 'anim', 'color',
         'dimen', 'xml', 'mipmap', 'plurals', 'bool', 'integer']

problems = []


def note(message):
    problems.append(message)


def collect_resources():
    """Map type -> set(names) declared anywhere under res/, plus per-file origins."""
    declared = {t: {} for t in TYPES}
    # A key translated into another locale is not a duplicate: only same-locale collisions are.
    seen = {t: {} for t in TYPES}
    for folder in sorted(os.listdir(RES)):
        path = os.path.join(RES, folder)
        if not os.path.isdir(path):
            continue
        locale = folder if '-' in folder else 'default' 
        for name in sorted(os.listdir(path)):
            full = os.path.join(path, name)
            if folder.startswith('values'):
                if not name.endswith('.xml'):
                    continue
                try:
                    root = ET.parse(full).getroot()
                except ET.ParseError as exc:
                    note('%s: malformed XML (%s)' % (os.path.relpath(full, ROOT), exc))
                    continue
                for child in root:
                    tag = child.tag
                    key = child.get('name')
                    if not key:
                        continue
                    rtype = 'array' if tag in ('string-array', 'integer-array', 'array') else tag
                    rtype = 'style' if tag == 'style' else rtype
                    if rtype == 'declare-styleable':
                        for inner in child:
                            if inner.tag == 'attr' and inner.get('name'):
                                declared['attr'].setdefault(inner.get('name'), full)
                        continue
                    if rtype in declared:
                        bucket = seen[rtype].setdefault(locale, {})
                        if key in bucket:
                            note('duplicate %s "%s" in %s and %s' % (
                                rtype, key, os.path.relpath(bucket[key], ROOT),
                                os.path.relpath(full, ROOT)))
                        bucket[key] = full
                        declared[rtype].setdefault(key, full)
            elif name.endswith('.xml'):
                base = name[:-4]
                rtype = folder.split('-')[0]
                if rtype in declared:
                    bucket = seen[rtype].setdefault(locale, {})
                    if base in bucket:
                        note('duplicate %s "%s" (%s and %s)' % (
                            rtype, base, os.path.relpath(bucket[base], ROOT),
                            os.path.relpath(full, ROOT)))
                    bucket[base] = full
                    declared[rtype].setdefault(base, full)
                # ids declared inline in layouts
                if rtype == 'layout':
                    for match in re.finditer(r'android:id="@\+id/([A-Za-z0-9_]+)"',
                                             open(full, encoding='utf-8').read()):
                        declared['id'].setdefault(match.group(1), full)
    # framework-free ids referenced only from Java need an entry in values/ids.xml
    return declared


def java_references():
    # The lookbehind keeps android.R.layout.simple_spinner_item out of the app-resource pool.
    pattern = re.compile(r'(?<![.\w])R\.(string|drawable|style|array|attr|id|layout|anim|color|'
                         r'dimen|xml|mipmap|plurals|bool|integer)\.([A-Za-z0-9_]+)')
    for dirpath, _, files in os.walk(JAVA):
        for name in sorted(files):
            if not name.endswith('.java'):
                continue
            full = os.path.join(dirpath, name)
            text = open(full, encoding='utf-8').read()
            for index, line in enumerate(text.splitlines(), 1):
                for match in pattern.finditer(line):
                    yield os.path.relpath(full, ROOT), index, match.group(1), match.group(2)


def res_references():
    pattern = re.compile(r'"@(string|drawable|style|array|color|dimen|id|layout|anim|xml|mipmap|'
                         r'bool|integer)/([A-Za-z0-9_.]+)"')
    for dirpath, _, files in os.walk(RES):
        for name in sorted(files):
            if not name.endswith('.xml'):
                continue
            full = os.path.join(dirpath, name)
            for index, line in enumerate(open(full, encoding='utf-8').read().splitlines(), 1):
                for match in pattern.finditer(line):
                    yield os.path.relpath(full, ROOT), index, match.group(1), match.group(2)


def style_variants(declared):
    """Styles inherit names: AppTheme.Light is also reachable as AppTheme_Light from Java."""
    extra = set()
    for name in declared['style']:
        extra.add(name.replace('.', '_'))
    return extra


def check_strings(declared):
    en = os.path.join(RES, 'values/strings.xml')
    hi = os.path.join(RES, 'values-hi/strings.xml')
    if not (os.path.exists(en) and os.path.exists(hi)):
        note('missing strings catalogue')
        return

    def catalogue(path):
        out = {}
        root = ET.parse(path).getroot()
        for child in root:
            if child.tag == 'string' and child.get('name'):
                text = ''.join(child.itertext())
                out[child.get('name')] = text
            elif child.tag in ('string-array', 'array') and child.get('name'):
                items = [i for i in child if i.tag == 'item']
                out[child.get('name')] = '\x00%d' % len(items)
        return out

    english = catalogue(en)
    hindi = catalogue(hi)
    for key in sorted(set(english) - set(hindi)):
        note('values-hi/strings.xml is missing "%s"' % key)
    for key in sorted(set(hindi) - set(english)):
        note('values/strings.xml is missing "%s" (present in Hindi only)' % key)

    placeholder = re.compile(r'%(?:(\d+)\$)?([sdf])')
    for key in sorted(set(english) & set(hindi)):
        a = english[key]
        b = hindi[key]
        if a.startswith('\x00') or b.startswith('\x00'):
            if a != b:
                note('array "%s" has a different item count per locale' % key)
            continue
        count_a = len(placeholder.findall(a))
        count_b = len(placeholder.findall(b))
        if count_a != count_b:
            note('placeholder count differs for "%s": en=%d hi=%d' % (key, count_a, count_b))
        types_a = sorted(t for _, t in placeholder.findall(a))
        types_b = sorted(t for _, t in placeholder.findall(b))
        if types_a != types_b:
            note('placeholder types differ for "%s": en=%s hi=%s' % (key, types_a, types_b))


def main():
    declared = collect_resources()
    styles = style_variants(declared)

    for path, line, rtype, name in java_references():
        pool = declared.get(rtype, {})
        if rtype == 'style':
            if name not in pool and name not in styles:
                note('%s:%d references missing R.style.%s' % (path, line, name))
        elif name not in pool:
            note('%s:%d references missing R.%s.%s' % (path, line, rtype, name))

    for path, line, rtype, name in res_references():
        if name.startswith('android:') or name.startswith('*android'):
            continue
        if rtype == 'style':
            if name not in declared['style'] and name.replace('.', '_') not in styles:
                note('%s:%d references missing @style/%s' % (path, line, name))
        elif name not in declared.get(rtype, {}):
            note('%s:%d references missing @%s/%s' % (path, line, rtype, name))

    check_strings(declared)

    total = sum(len(v) for v in declared.values())
    if problems:
        print('UI reference check FAILED (%d problems, %d resources known)' % (
            len(problems), total))
        for problem in problems:
            print('  - ' + problem)
        return 1
    print('UI reference check passed (%d resources known, all Java/res references resolve, '
          'en/hi catalogues aligned)' % total)
    return 0


if __name__ == '__main__':
    sys.exit(main())
