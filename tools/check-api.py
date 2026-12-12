#!/usr/bin/env python3
"""Compile-plausibility checker for the hand-written Android app.

There is no JDK in this workspace, so a typo'd method name, a wrong argument count or a missing
constant would otherwise only surface in CI (and CI reports assertion text, not stack traces).
This script parses every Java file under ``app/src/main/java`` — nested types, multi-line
signatures, comma-separated field declarators and enum constants included — and then verifies:

  * every static call ``Type.member(...)`` resolves to a declaration in that project type, with a
    matching arity (overloads counted, varargs accepted);
  * every constant read ``Type.NAME`` resolves to a declared field or enum constant;
  * every instance call on the well-known receivers (``ds``/``ds()`` → Ds, ``host``/``host()`` →
    Host, ``navigation`` → BottomNav) resolves against that type;
  * every ``getString``/``s`` call passes exactly as many arguments as the format string in
    ``res/values/strings.xml`` has placeholders (a mismatch is a runtime crash, never a compile
    error).

Members of anonymous inner classes are attributed to the enclosing type, which can only hide an
error, never invent one. Usage: ``python3 tools/check-api.py``.
"""

from __future__ import annotations

import os
import re
import sys

JAVA_ROOT = os.path.join('app', 'src', 'main', 'java')
STRINGS = os.path.join('app', 'src', 'main', 'res', 'values', 'strings.xml')

MODIFIERS = r'(?:(?:public|protected|private|static|final|abstract|synchronized|native|default)\s+)+'
TYPE_DECL = re.compile(r'^(?:' + MODIFIERS + r')?(?:class|interface|enum|@interface)\s+(\w+)')
METHOD = re.compile(r'^(?:' + MODIFIERS + r')?([\w.<>\[\],?\s]+?)\s+(\w+)\s*\((.*)\)$')
CTOR = re.compile(r'^(?:public|protected|private)\s+(\w+)\s*\((.*)\)$')
FIELD = re.compile(r'^' + MODIFIERS + r'([\w.<>\[\],?\s]+?)\s+(.+)$')
CONTROL = ('if', 'for', 'while', 'switch', 'catch', 'try', 'else', 'return', 'new', 'do',
           'synchronized', 'throw', 'case', 'assert', 'package', 'import', 'super', 'this')
SKIP_OWNERS = ('Build', 'Integer', 'Long', 'String', 'Math', 'System', 'Locale', 'Float', 'Double',
               'Boolean', 'Arrays', 'Collections', 'Character', 'Byte', 'Short', 'TimeZone',
               'Calendar', 'GregorianCalendar', 'Settings', 'ProcessBuilder', 'Objects',
               'StrictMode', 'SimpleDateFormat', 'Date', 'Uri', 'Intent', 'Bundle')


class TypeDecl(object):
    def __init__(self, name, kind):
        self.name = name
        self.kind = kind
        self.parent = None
        self.methods = {}   # name -> [(min_arity, varargs)]
        self.fields = set()
        self.ctors = {}


def split_top_level(text, separator=','):
    parts = []
    depth = 0
    current = ''
    i = 0
    while i < len(text):
        ch = text[i]
        if ch in '([{<':
            depth += 1
        elif ch in ')]}>':
            depth -= 1
        if ch == separator and depth == 0:
            parts.append(current)
            current = ''
        else:
            current += ch
        i += 1
    if current.strip():
        parts.append(current)
    return parts


def chunks(source):
    """Yields (text, depth, terminator) units: declarations and headers, with braces tracked."""
    out = []
    buf = ''
    depth = 0
    i = 0
    n = len(source)
    while i < n:
        ch = source[i]
        if ch == '/' and i + 1 < n and source[i + 1] == '/':
            j = source.find('\n', i)
            i = j if j >= 0 else n
            continue
        if ch == '/' and i + 1 < n and source[i + 1] == '*':
            j = source.find('*/', i + 2)
            i = (j + 2) if j >= 0 else n
            continue
        if ch == '"' or ch == "'":
            quote = ch
            buf += ch
            i += 1
            while i < n:
                cur = source[i]
                buf += cur
                if cur == '\\':
                    if i + 1 < n:
                        buf += source[i + 1]
                    i += 2
                    continue
                i += 1
                if cur == quote:
                    break
            continue
        if ch == '{':
            out.append((buf.strip(), depth, '{'))
            buf = ''
            depth += 1
            i += 1
            continue
        if ch == '}':
            if buf.strip():
                out.append((buf.strip(), depth, ';'))
            buf = ''
            depth -= 1
            out.append(('', depth, '}'))
            i += 1
            continue
        if ch == ';':
            out.append((buf.strip(), depth, ';'))
            buf = ''
            i += 1
            continue
        buf += ch
        i += 1
    if buf.strip():
        out.append((buf.strip(), depth, ';'))
    return out


def arity(params):
    params = params.strip()
    if not params:
        return (0, False)
    parts = [p for p in split_top_level(params) if p.strip()]
    varargs = params.rstrip().endswith('...')
    return (max(0, len(parts) - 1) if varargs else len(parts), varargs)


def record_method(decl, name, params):
    lo, va = arity(params)
    decl.methods.setdefault(name, []).append((lo, va))


def record_fields(decl, rest):
    for part in split_top_level(rest):
        m = re.match(r'^[\[\]\s]*(\w+)', part.strip())
        if m:
            decl.fields.add(m.group(1))


def strip_comments(source):
    """Blanks out comments in place, so offsets and line numbers stay valid."""
    out = list(source)
    i = 0
    n = len(source)
    while i < n:
        ch = source[i]
        if ch == '"' or ch == "'":
            quote = ch
            i += 1
            while i < n:
                if source[i] == '\\':
                    i += 2
                    continue
                if source[i] == quote:
                    i += 1
                    break
                i += 1
            continue
        if ch == '/' and i + 1 < n and source[i + 1] in '/*':
            block = source[i + 1] == '*'
            end = source.find('*/', i + 2) if block else source.find('\n', i)
            if end < 0:
                end = n
            elif block:
                end += 2
            for j in range(i, end):
                if out[j] != '\n':
                    out[j] = ' '
            i = end
            continue
        i += 1
    return ''.join(out)


def parse_file(path):
    source = open(path, encoding='utf-8').read()
    types = {}          # simple name -> TypeDecl
    order = []
    stack = []          # (TypeDecl, depth_after_open)

    def innermost(depth):
        for decl, opened in reversed(stack):
            if opened <= depth:
                return decl
        return None

    for text, depth, terminator in chunks(source):
        if terminator == '}':
            while stack and stack[-1][1] > depth:
                stack.pop()
            continue
        if not text:
            continue
        first = text.split(None, 1)[0] if text.split() else ''
        base = first.split('(')[0]
        if base in CONTROL:
            if terminator == '{':
                stack.append((innermost(depth) or TypeDecl('<anon>', 'class'), depth + 1))
            continue
        flat = ' '.join(text.split())
        m = TYPE_DECL.match(flat)
        if m and terminator == '{':
            name = m.group(1)
            kind = 'enum' if re.search(r'\benum\s+' + re.escape(name), flat) else 'class'
            extends = re.search(r'\bextends\s+([\w.]+)', flat)
            decl = types.get(name)
            if decl is None:
                decl = TypeDecl(name, kind)
                types[name] = decl
                order.append(name)
            if extends:
                decl.parent = extends.group(1).split('.')[-1]
            stack.append((decl, depth + 1))
            continue
        owner = innermost(depth)
        if owner is None:
            continue
        body = ' '.join(text.split())
        if terminator == '{':
            m = CTOR.match(body)
            if m and m.group(1) == owner.name:
                lo, va = arity(m.group(2))
                owner.ctors.setdefault(owner.name, []).append((lo, va))
                stack.append((owner, depth + 1))
                continue
            m = METHOD.match(body)
            if m:
                record_method(owner, m.group(2), m.group(3))
                stack.append((owner, depth + 1))
                continue
            # A field whose initialiser is a block: `static final int[] X = { ... };`
            m = FIELD.match(body)
            if m and '=' in body:
                record_fields(owner, m.group(2))
            stack.append((owner, depth + 1))
            continue
        # terminator == ';' : field, abstract method or enum constant
        if owner.kind == 'enum' and not owner.methods and not owner.fields \
                and re.match(r'^[A-Z][A-Z0-9_]*(\s*\([^)]*\))?\s*(,\s*[A-Z][A-Z0-9_]*(\s*\([^)]*\))?\s*)*$',
                             body.replace('\n', ' ').strip()):
            for part in split_top_level(body):
                name = re.match(r'^\s*(\w+)', part)
                if name:
                    owner.fields.add(name.group(1))
            continue
        m = METHOD.match(body)
        if m and '(' in body:
            record_method(owner, m.group(2), m.group(3))
            continue
        m = FIELD.match(body)
        if m:
            record_fields(owner, m.group(2))
            continue
        m = re.match(r'^(\w+)\s*$', body)
        if m and owner.kind == 'enum':
            owner.fields.add(m.group(1))
    return types, order


def balanced_args(source, open_index):
    depth = 0
    in_string = False
    in_char = False
    start = open_index + 1
    i = open_index
    while i < len(source):
        ch = source[i]
        if in_string:
            if ch == '\\':
                i += 2
                continue
            if ch == '"':
                in_string = False
        elif in_char:
            if ch == '\\':
                i += 2
                continue
            if ch == "'":
                in_char = False
        elif ch == '"':
            in_string = True
        elif ch == "'":
            in_char = True
        elif ch in '([{':
            depth += 1
        elif ch in ')]}':
            depth -= 1
            if depth == 0:
                return source[start:i]
        i += 1
    return ''


def count_args(text):
    text = text.strip()
    if not text:
        return 0
    depth = 0
    count = 1
    in_string = False
    i = 0
    while i < len(text):
        ch = text[i]
        if in_string:
            if ch == '\\':
                i += 2
                continue
            if ch == '"':
                in_string = False
        elif ch == '"':
            in_string = True
        elif ch in '([{':
            depth += 1
        elif ch in ')]}':
            depth -= 1
        elif ch == ',' and depth == 0:
            count += 1
        i += 1
    return count


def placeholders(value):
    value = re.sub(r'<[^>]+>', '', value)
    positional = re.findall(r'%(\d+)\$', value)
    if positional:
        return max(int(p) for p in positional)
    return len(re.findall(r'%(?![%])[sdifge]', value)) or None


def check_format_strings(paths, errors):
    if not os.path.exists(STRINGS):
        return
    catalogue = {}
    source = open(STRINGS, encoding='utf-8').read()
    for m in re.finditer(r'<string name="([^"]+)"[^>]*>(.*?)</string>', source, re.S):
        catalogue[m.group(1)] = m.group(2)

    caller = re.compile(r'(?<![\w.])(?:getString|getQuantityString|s)\s*(?P<paren>\()\s*'
                        r'R\.string\.(\w+)\s*(,)?')
    for path in paths:
        text = strip_comments(open(path, encoding='utf-8').read())
        for m in caller.finditer(text):
            name = m.group(2)
            if name not in catalogue:
                continue    # missing resources are check-ui-refs.py's job
            expected = placeholders(catalogue[name])
            args = balanced_args(text, m.start('paren'))
            count = count_args(args)
            supplied = 0 if m.group(3) is None else count - 1
            if supplied != (expected or 0):
                line_no = text.count('\n', 0, m.start()) + 1
                errors.append('%s:%d: R.string.%s takes %d format args, call supplies %d'
                              % (path, line_no, name, expected or 0, supplied))


JAVA_LANG = frozenset([
    "String", "Integer", "Long", "Float", "Double", "Boolean", "Math", "System", "Object",
    "Class", "Exception", "RuntimeException", "Throwable", "Error", "StringBuilder",
    "StringBuffer", "CharSequence", "Number", "Byte", "Short", "Character", "Iterable",
    "Comparable", "Void", "Enum", "Override", "Deprecated", "SuppressWarnings",
    "FunctionalInterface", "SafeVarargs", "IllegalArgumentException", "IllegalStateException",
    "NullPointerException", "UnsupportedOperationException", "InterruptedException",
    "Cloneable", "Runnable", "Thread", "Package", "StrictMode", "ProcessBuilder",
    "NumberFormatException", "ArrayIndexOutOfBoundsException", "ClassCastException",
    "ArithmeticException", "IndexOutOfBoundsException", "StackTraceElement", "CharSequence",
])


# Member types of framework superclasses (View.OnClickListener, RemoteViewsService
# .RemoteViewsFactory, ...) resolve unqualified inside a subclass, which this parser cannot see.
INHERITED_FRAMEWORK_TYPES = frozenset([
    "OnClickListener", "OnLongClickListener", "OnTouchListener", "OnKeyListener",
    "OnFocusChangeListener", "OnLayoutChangeListener", "OnAttachStateChangeListener",
    "LayoutParams", "RemoteViewsFactory", "RemoteViews", "Builder", "SimpleItemAnimator",
    "ViewHolder", "Callback", "State", "AnimatorListener", "AnimationListener",
])


def blank_strings(source):
    """Replaces string/char literal contents with spaces, preserving offsets."""
    out = list(source)
    i = 0
    n = len(source)
    while i < n:
        ch = source[i]
        if ch == '"' or ch == "'":
            quote = ch
            i += 1
            while i < n:
                if source[i] == '\\':
                    out[i] = ' '
                    if i + 1 < n:
                        out[i + 1] = ' '
                    i += 2
                    continue
                if source[i] == quote:
                    i += 1
                    break
                out[i] = ' '
                i += 1
            continue
        i += 1
    return ''.join(out)


def brace_block(source, open_index):
    """Returns the index just past the block opened at open_index, or -1."""
    depth = 0
    i = open_index
    n = len(source)
    while i < n:
        ch = source[i]
        if ch == '"':
            i += 1
            while i < n:
                if source[i] == '\\':
                    i += 2
                    continue
                if source[i] == '"':
                    i += 1
                    break
                i += 1
            continue
        if ch == '{':
            depth += 1
        elif ch == '}':
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return -1


SELF_REFERENCE = re.compile(
    r'\bfinal\s+[\w.<>\[\]]+\s+(\w+)\s*=\s*new\s+[\w.]+\s*\([^)]*\)\s*\{')


def check_self_references(paths, errors):
    """javac rejects a final local read from an anonymous class inside its own initialiser with
    "variable X might not have been initialized" — the holder-array pattern avoids it."""
    for path in paths:
        text = strip_comments(open(path, encoding='utf-8').read())
        for m in SELF_REFERENCE.finditer(text):
            name = m.group(1)
            end = brace_block(text, text.index('{', m.start()))
            if end < 0:
                continue
            if re.search(r'(?<![\w.])' + re.escape(name) + r'\b', text[m.end():end]):
                errors.append('%s:%d: %s is read inside its own initialiser; use a holder array'
                              % (path, text.count('\n', 0, m.start()) + 1, name))


ATTACH = re.compile(r'(?:\.addView\(\s*|(?<![\w.])add\(\s*\w+\s*,\s*)(\w+)\s*[,)]')
DETACH_ONE = re.compile(r'\.removeView\(\s*(\w+)\s*\)')
DETACH_ALL = re.compile(r'\.removeAllViews\(\s*\)')
ASSIGN = re.compile(r'(?<![\w.=<>!+\-*/%&|^])(\w+)\s*=(?!=)')
BODY_OPEN = re.compile(r'\)\s*(?:throws\s+[\w.,\s]+)?\{')
NOT_A_METHOD = ('if', 'for', 'while', 'switch', 'catch', 'synchronized', 'else', 'do', 'try',
                'new', 'return')


def check_double_parents(paths, errors):
    """A view added to two parents throws IllegalStateException("child already has a parent")
    the moment the second add runs — at inflation time, so it takes the whole activity down.

    Within each method body, track which variables are currently attached. A second attach of the
    same variable is an error unless a removeView/removeAllViews or a reassignment of that
    variable happened in between (the loop-and-rebuild pattern is legitimate).
    """
    for path in paths:
        text = strip_comments(open(path, encoding='utf-8').read())
        seen = set()
        for m in BODY_OPEN.finditer(text):
            head_start = text.rfind('\n', 0, m.start()) + 1
            head = text[max(0, m.start() - 300):m.start() + 1]
            if re.search(r'\b(?:' + '|'.join(NOT_A_METHOD) + r')\s*\([^)]*$', head):
                continue    # control statement or anonymous-class constructor, not a method
            end = brace_block(text, m.end() - 1)
            if end < 0:
                continue
            body = text[m.end():end - 1]
            base = m.end()

            events = []
            for e in ATTACH.finditer(body):
                events.append((e.start(), 'add', e.group(1)))
            for e in DETACH_ONE.finditer(body):
                events.append((e.start(), 'rm', e.group(1)))
            for e in DETACH_ALL.finditer(body):
                events.append((e.start(), 'rmall', None))
            for e in ASSIGN.finditer(body):
                events.append((e.start(), 'assign', e.group(1)))
            events.sort()

            attached = {}
            for pos, kind, name in events:
                if kind == 'rmall':
                    attached = {}
                elif kind == 'assign':
                    attached.pop(name, None)
                elif kind == 'rm':
                    attached.pop(name, None)
                elif name in attached:
                    key = (path, name, attached[name])
                    if key in seen:
                        continue
                    seen.add(key)
                    errors.append(
                        '%s:%d: %s is added to a second parent (first added at line %d) — '
                        'IllegalStateException at runtime'
                        % (path, text.count('\n', 0, base + pos) + 1, name,
                           text.count('\n', 0, base + attached[name]) + 1))
                else:
                    attached[name] = pos


def check_imports(paths, errors):
    """Every capitalised simple name must be declared locally, imported, or in the same package.

    A missing import is the one compile error the name/arity checks cannot see, and it is the
    easiest to make when a screen is written against four helper classes at once.
    """
    packages = {}
    sources = {}
    for path in paths:
        packages.setdefault(os.path.dirname(path), set()).add(os.path.basename(path)[:-5])
        sources[path] = strip_comments(open(path, encoding='utf-8').read())

    identifier = re.compile(r'(?<![\w.])([A-Z][A-Za-z0-9_]*)')
    for path in paths:
        text = sources[path]
        blanked = blank_strings(text)
        own = os.path.basename(path)[:-5]

        declared = set(packages[os.path.dirname(path)])
        declared.add(own)
        for name, decl in parse_file(path)[0].items():
            declared.add(name)
            declared |= decl.fields
            declared |= set(decl.methods)
        wildcard = False
        for m in re.finditer(r'^\s*import\s+(?:static\s+)?([\w.]+)(\.\*)?\s*;', text, re.M):
            if m.group(2):
                wildcard = True
                continue
            declared.add(m.group(1).split('.')[-1])
        # Fully qualified uses (android.view.View, java.util.List) declare their own names.
        for m in re.finditer(r'((?:\w+\.)+)[A-Z]\w*', blanked):
            for part in m.group(1).split('.'):
                if part[:1].isupper():
                    declared.add(part)

        for m in identifier.finditer(blanked):
            name = m.group(1)
            # Constants (TAB_KEY, RESULT_OK) are members, never types, so they need no import.
            if len(name) < 2 or name == name.upper() or name in declared or name in JAVA_LANG \
                    or name in INHERITED_FRAMEWORK_TYPES:
                continue
            line_no = blanked.count('\n', 0, m.start()) + 1
            errors.append('%s:%d: %s is used but never imported or declared%s'
                          % (path, line_no, name, ' (wildcard import present)' if wildcard else ''))


RECEIVERS = {'ds': 'Ds', 'ds()': 'Ds', 'host': 'Host', 'host()': 'Host',
             'navigation': 'BottomNav'}


def shadowed_receivers(text):
    """Names of the known receivers that a local declaration rebinds in this file."""
    shadowed = {}
    for m in re.finditer(r'\b([A-Z]\w*)(?:<[^>]*>)?\s+(ds|host|navigation)\s*(?:=|;|\))', text):
        shadowed[m.group(2)] = m.group(1)
    return shadowed


def inherits_unmodelled(index, type_name, seen=None):
    """True when a type's ancestry leaves the project (framework members cannot be verified)."""
    seen = seen or set()
    if type_name in seen or type_name not in index:
        return True
    seen.add(type_name)
    decl = index[type_name]
    if decl.parent is None:
        return False
    return inherits_unmodelled(index, decl.parent, seen)


def main():
    paths = []
    for root, _dirs, names in os.walk(JAVA_ROOT):
        for name in sorted(names):
            if name.endswith('.java'):
                paths.append(os.path.join(root, name))
    paths.sort()

    index = {}
    for path in paths:
        types, _order = parse_file(path)
        for name, decl in types.items():
            index.setdefault(name, TypeDecl(name, decl.kind))
            merged = index[name]
            merged.parent = merged.parent or decl.parent
            for method, overloads in decl.methods.items():
                merged.methods.setdefault(method, []).extend(overloads)
            merged.fields |= decl.fields
            for ctor, overloads in decl.ctors.items():
                merged.ctors.setdefault(ctor, []).extend(overloads)

    errors = []
    static_call = re.compile(r'(?<![\w.])([A-Z]\w*)\.(\w+)\s*(?P<paren>\()')
    constant = re.compile(r'(?<![\w.])([A-Z]\w*)\.([A-Z][A-Z0-9_]*)(?![A-Za-z0-9_])')
    instance = re.compile(r'(?<![\w.])(%s)\.(\w+)\s*(?P<paren>\()'
                          % '|'.join(re.escape(r) for r in RECEIVERS))

    for path in paths:
        text = strip_comments(open(path, encoding='utf-8').read())
        own = os.path.basename(path)[:-5]
        lines = text.splitlines()
        shadows = shadowed_receivers(text)

        def skip(offset):
            return lines[text.count('\n', 0, offset)].strip().startswith(('import ', 'package '))

        for m in static_call.finditer(text):
            owner, member = m.group(1), m.group(2)
            if owner in SKIP_OWNERS or owner not in index or owner == own or skip(m.start()):
                continue
            decl = index[owner]
            if member in decl.methods or member in decl.ctors:
                args = count_args(balanced_args(text, m.start('paren')))
                overloads = decl.methods.get(member) or decl.ctors.get(member) or []
                if not any((args >= lo and (va or args == lo)) for lo, va in overloads):
                    expected = '/'.join(str(lo) + ('+' if va else '') for lo, va in overloads)
                    errors.append('%s:%d: %s.%s called with %d args, declares %s'
                                  % (path, text.count('\n', 0, m.start()) + 1, owner, member,
                                     args, expected))
                continue
            if member in index:
                continue    # nested type reference
            if member[0].isupper():
                continue    # unmodelled (nested type or generated class)
            errors.append('%s:%d: %s.%s(...) is not declared in %s'
                          % (path, text.count('\n', 0, m.start()) + 1, owner, member, owner))

        for m in constant.finditer(text):
            owner, member = m.group(1), m.group(2)
            if owner in SKIP_OWNERS or owner not in index or owner == own or skip(m.start()):
                continue
            decl = index[owner]
            if member not in decl.fields and member not in decl.methods:
                errors.append('%s:%d: %s.%s is not declared in %s'
                              % (path, text.count('\n', 0, m.start()) + 1, owner, member, owner))

        for m in instance.finditer(text):
            receiver = m.group(1).replace('()', '')
            member = m.group(2)
            owner = shadows.get(receiver, RECEIVERS[m.group(1)])
            if owner not in index or inherits_unmodelled(index, owner):
                continue
            decl = index[owner]
            if member in decl.methods or member in decl.fields:
                args = count_args(balanced_args(text, m.start('paren')))
                overloads = decl.methods.get(member) or []
                if overloads and not any((args >= lo and (va or args == lo))
                                         for lo, va in overloads):
                    expected = '/'.join(str(lo) + ('+' if va else '') for lo, va in overloads)
                    errors.append('%s:%d: %s.%s called with %d args, declares %s'
                                  % (path, text.count('\n', 0, m.start()) + 1, m.group(1), member,
                                     args, expected))
                continue
            errors.append('%s:%d: %s.%s is not declared in %s'
                          % (path, text.count('\n', 0, m.start()) + 1, m.group(1), member, owner))

    check_format_strings(paths, errors)
    check_self_references(paths, errors)
    check_double_parents(paths, errors)
    check_imports(paths, errors)

    if errors:
        print('API check FAILED (%d):' % len(errors))
        for error in errors:
            print('  - ' + error)
        return 1
    print('API check passed (%d java files, %d project types indexed)' % (len(paths), len(index)))
    return 0


if __name__ == '__main__':
    sys.exit(main())
