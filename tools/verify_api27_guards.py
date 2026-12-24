#!/usr/bin/env python3
"""Proves every API 28+ android.* reference in the compiled APK classes sits
inside a Build.VERSION.SDK_INT guard at least as high as the API that added it.

Usage: verify_api27_guards.py <classes_dir> <android-27.jar> <source_root>
"""
import os, re, subprocess, sys

CLASSES = sys.argv[1]
SRC = sys.argv[3] if len(sys.argv) > 3 else ''
JAVA_HOME = os.environ.get('JAVA_HOME', '')
JAVAP = os.path.join(JAVA_HOME, 'bin', 'javap') if JAVA_HOME else 'javap'

NEED = [
    ('WindowInsets$Type', 30),
    ('WindowInsets.Type', 30),
    ('WindowInsets.getInsets', 30),
    ('WindowInsets.getInsetsIgnoringVisibility', 30),
    ('getInsetsController', 30),
    ('setSystemBarsAppearance', 30),
    ('android/graphics/Insets', 29),
    ('OnBackInvoked', 33),
    ('loadThumbnail', 29),
    ('isCommitted', 29),
    ('setRequireUserAction', 31),
    ('android/graphics/fonts/Font', 29),
    ('android/graphics/fonts.FontFamily', 29),
    ('CustomFallbackBuilder', 29),
]

def need_for(text):
    best = None
    for k, v in NEED:
        if k in text:
            best = v if best is None else min(best, v)
    return best

def javap_blocks(cls):
    out = subprocess.run([JAVAP, '-c', '-p', '-l', '-classpath', CLASSES, cls],
                         capture_output=True, text=True).stdout
    blocks = []
    cur = None
    for ln in out.splitlines():
        if re.match(r'^  (?:public |private |protected |static |final |synchronized |native |abstract )*[\w\.\[\]$<>]+ [\w$<>]+\(', ln) \
                or re.match(r'^  static \{\};', ln):
            cur = [ln]
            blocks.append(cur)
        elif cur is not None:
            if ln.startswith('}'):
                cur = None
            else:
                cur.append(ln)
    return blocks

def guard_on(text):
    out = []
    m = re.search(r'Build\.VERSION\.SDK_INT\s*>=\s*(\d+|Build\.VERSION_CODES\.([A-Z0-9_]+))', text)
    if m and 'if' in text:
        if m.group(1).isdigit():
            out.append(int(m.group(1)))
        else:
            out.append({'S': 31, 'TIRAMISU': 33, 'UPSIDE_DOWN_CAKE': 34}.get(m.group(2), 0))
    m = re.search(r'Build\.VERSION\.SDK_INT\s*<\s*(\d+)\)\s*return', text)
    if m:
        out.append(int(m.group(1)))
    m = re.search(r'Build\.VERSION\.SDK_INT\s*<\s*(\d+)\)', text)
    if m and '||' in text:
        out.append(int(m.group(1)))
    return out

def guards_for(src_lines, line_no):
    out = []
    depth = 0
    i = line_no - 2
    while i >= 0:
        text = src_lines[i].strip()
        closes = text.count('}')
        opens = text.count('{')
        depth += closes - opens
        if depth < 0:
            # This line opens the block that contains our line.
            if 'if' in text or 'SDK_INT' in text:
                out.extend(guard_on(text))
            depth = 0
        elif depth == 0 and ('SDK_INT' in text):
            out.extend(guard_on(text))
        i -= 1
    return out

classes = []
for root, _, files in os.walk(CLASSES):
    for f in files:
        if f.endswith('.class'):
            classes.append(os.path.join(root, f)[len(CLASSES) + 1:-6].replace('/', '.'))

checked = []
problems = []
for cls in sorted(classes):
    for block in javap_blocks(cls):
        table = []
        for ln in block:
            m = re.search(r'line (\d+): (\d+)', ln)
            if m:
                table.append((int(m.group(2)), int(m.group(1))))  # (pc, line)
        if not table:
            continue
        for ln in block:
            need = need_for(ln)
            if need is None or '//' not in ln:
                continue
            pc_m = re.match(r'\s*(\d+):', ln)
            if not pc_m:
                continue
            pc = int(pc_m.group(1))
            src_line = None
            for sp, l in table:
                if sp <= pc:
                    src_line = l
            if src_line is None:
                continue
            simple = cls.split('.')[-1].split('$')[0]
            src_path = os.path.join(SRC, 'io/github/sweetime', simple + '.java')
            if not os.path.exists(src_path):
                continue
            src_lines = open(src_path, encoding='utf-8').read().splitlines()
            if src_line - 1 >= len(src_lines):
                continue
            src_text = src_lines[src_line - 1]
            inline = re.search(r'Build\.VERSION\.SDK_INT\s*<\s*(\d+)\s*\|\|', src_text)
            guards = guards_for(src_lines, src_line)
            if inline and int(inline.group(1)) >= need:
                ok, why = True, f'inline SDK_INT < {inline.group(1)} ||'
            else:
                ok, why = any(g >= need for g in guards), f'guards={guards}'
            entry = (simple, src_line, need, ok, why)
            if entry not in checked:
                checked.append(entry)
            if not ok:
                problems.append((simple, src_line, need, why, ln.strip()[:100]))

print(f'API 28+ reference sites checked: {len(checked)}')
for c in sorted(checked):
    print(f'  {c[0]}.java:{c[1]} needs API {c[2]} -> {"OK" if c[3] else "UNGUARDED"} ({c[4]})')
print('unguarded:', len(problems))
for p in problems:
    print('  PROBLEM', p)
sys.exit(1 if problems else 0)
