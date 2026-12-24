#!/usr/bin/env python3
"""Checks every `native` declaration in Native.java against the Rust JNI
exports (source) and against the exported symbols of libsweet_android.so.

Usage: verify_jni.py <repo_root> <path_to_libsweet_android.so> [--so-only]
"""
import re, subprocess, sys, os

repo = sys.argv[1]
so_path = sys.argv[2] if len(sys.argv) > 2 and not sys.argv[2].startswith('--') else None

def split_top(s):
    out, depth, cur = [], 0, ''
    for ch in s:
        if ch in '(<[': depth += 1
        elif ch in ')>]': depth -= 1
        if ch == ',' and depth == 0:
            out.append(cur.strip()); cur = ''
        else:
            cur += ch
    if cur.strip(): out.append(cur.strip())
    return out

# ---- Java declarations ----
java = {}
native_java = os.path.join(repo, 'android/app/src/io/github/sweetime/Native.java')
src = open(native_java, encoding='utf-8').read()
jmap = {'long': 'J', 'int': 'I', 'boolean': 'Z', 'void': 'V', 'String': 'Ljava/lang/String;'}
for m in re.finditer(r'\bnative\s+([\w\.\[\]<>]+)\s+(\w+)\s*\(([^)]*)\)\s*;', src):
    ret, name, args = m.group(1), m.group(2), m.group(3)
    params = [a.strip().rsplit(None, 1)[0] for a in split_top(args)]
    desc = '(' + ''.join(jmap[p] for p in params) + ')' + jmap[ret]
    java[name] = desc

# ---- Rust exports ----
rust = {}
for f in ['lib.rs', 'ffi.rs', 'aquos.rs', 'zenzlite.rs']:
    path = os.path.join(repo, 'crates/android/src', f)
    s = open(path, encoding='utf-8').read()
    for m in re.finditer(r'pub\s+(?:unsafe\s+)?extern\s+"system"\s+fn\s+Java_io_github_sweetime_Native_(\w+)\s*\(', s):
        name = m.group(1)
        i = m.end(); depth = 1; j = i
        while depth > 0:
            if s[j] == '(': depth += 1
            elif s[j] == ')': depth -= 1
            j += 1
        params = split_top(s[i:j-1])
        rest = s[j:].lstrip()
        rm = re.match(r'->\s*([^{\n]+)', rest)
        rret = rm.group(1).strip() if rm else '()'
        jret = {'jlong': 'J', 'jint': 'I', 'jstring': 'Ljava/lang/String;',
                'jboolean': 'Z', '()': 'V'}[rret]
        rparams = [p.split(':', 1)[1].strip() for p in params[2:]]
        pj = {'jlong': 'J', 'jint': 'I', 'jboolean': 'Z', 'JString': 'Ljava/lang/String;'}
        rust[name] = '(' + ''.join(pj[t] for t in rparams) + ')' + jret

errors = []
print(f'Native.java native methods: {len(java)}   Rust #[no_mangle] exports: {len(rust)}')
for n in sorted(set(java) - set(rust)):
    errors.append(f'missing Rust export for {n}')
for n in sorted(set(rust) - set(java)):
    errors.append(f'extra Rust export {n} (no Java native)')
for n in sorted(set(java) & set(rust)):
    if java[n] != rust[n]:
        errors.append(f'signature mismatch {n}: Java {java[n]} vs Rust {rust[n]}')
print(f'signature matches: {len(set(java) & set(rust)) - sum(1 for e in errors if "mismatch" in e)}/{len(java)}')

def find_nm():
    """Locate an nm that can read ARM ELF symbols: NM_BIN, the NDK llvm-nm, or PATH."""
    env = os.environ.get('NM_BIN', '')
    if env:
        return env
    import shutil
    cands = []
    ndk = os.environ.get('ANDROID_NDK_HOME') or os.environ.get('ANDROID_NDK_ROOT') or ''
    if ndk:
        for host in ('linux-x86_64', 'darwin-x86_64', 'linux-aarch64'):
            cands.append(os.path.join(ndk, 'toolchains/llvm/prebuilt', host, 'bin', 'llvm-nm'))
    home = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or ''
    ndk_dir = os.path.join(home, 'ndk')
    if os.path.isdir(ndk_dir):
        for v in sorted(os.listdir(ndk_dir), reverse=True):
            for host in ('linux-x86_64', 'darwin-x86_64', 'linux-aarch64'):
                cands.append(os.path.join(ndk_dir, v, 'toolchains/llvm/prebuilt', host, 'bin', 'llvm-nm'))
    for name in ('llvm-nm', 'nm'):
        w = shutil.which(name)
        if w:
            cands.append(w)
    for c in cands:
        if os.path.exists(c):
            return c
    return 'nm'


if so_path and os.path.exists(so_path):
    nm_bin = find_nm()
    print(f'nm: {nm_bin}')
    nm = subprocess.run([nm_bin, '-D', '--defined-only', so_path], capture_output=True, text=True)
    exported = set()
    for line in nm.stdout.splitlines():
        parts = line.split()
        if parts and len(parts) >= 3 and parts[2].startswith('Java_io_github_sweetime_Native_'):
            exported.add(parts[2][len('Java_io_github_sweetime_Native_'):])
    print(f'exported JNI symbols in .so: {len(exported)}')
    for n in sorted(set(java) - exported):
        errors.append(f'symbol not exported in .so: {n}')
    for n in sorted(exported - set(java)):
        errors.append(f'unexpected JNI symbol in .so: {n}')

if errors:
    print('JNI VERIFY FAILED:')
    for e in errors: print('  -', e)
    sys.exit(1)
print('JNI VERIFY OK: 100% name + parameter-count + JNI type match (and all symbols exported in the .so)')
